"""Find the database's IP addresses, even on a laptop whose DNS keeps failing.

The AI service runs on the presenter's laptop. Some home networks answer the first lookup of a cloud
database's host name and then report "nodename nor servname provided, or not known" for minutes. When the
laptop's own lookup fails, this module uses addresses that worked in the last few minutes, or asks a public
DNS-over-HTTPS resolver (Google, then Cloudflare). Postgres still gets the real host name for TLS, so Neon's
routing (SNI) works exactly as before; only the address lookup changes.
"""

from __future__ import annotations

import asyncio
import ipaddress
import logging
import re
import socket
import time
from collections.abc import Awaitable, Callable

import httpx

logger = logging.getLogger("nexaops.retrieval")

PUBLIC_DNS_RESOLVERS: tuple[tuple[str, str, dict[str, str]], ...] = (
    ("Google public DNS", "https://dns.google/resolve", {}),
    ("Cloudflare public DNS", "https://cloudflare-dns.com/dns-query", {"accept": "application/dns-json"}),
)
_HOST_NAME = re.compile(
    r"^(?=.{1,253}$)[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?(?:\.[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?)+$"
)
_REMEMBER_SECONDS = 300
_MIN_TTL_SECONDS = 60
_MAX_TTL_SECONDS = 3600
_PUBLIC_DNS_TIMEOUT_SECONDS = 3.0

SystemLookup = Callable[[str, int], Awaitable[list[str]]]


async def system_lookup(host: str, port: int) -> list[str]:
    """This machine's normal lookup (the same call the Postgres driver makes)."""
    infos = await asyncio.get_running_loop().getaddrinfo(
        host, port, type=socket.SOCK_STREAM, proto=socket.IPPROTO_TCP
    )
    addresses: list[str] = []
    for info in infos:
        address = str(info[4][0])
        if address not in addresses:
            addresses.append(address)
    return addresses


class DatabaseAddressResolver:
    def __init__(
        self,
        *,
        lookup: SystemLookup = system_lookup,
        transport: httpx.AsyncBaseTransport | None = None,
        clock: Callable[[], float] = time.monotonic,
    ) -> None:
        self._lookup = lookup
        self._transport = transport
        self._clock = clock
        self._remembered: dict[str, tuple[list[str], float]] = {}

    async def addresses(self, host: str, port: int, *, public_dns: bool = True) -> list[str] | None:
        """Addresses to connect to, or None to let the Postgres driver look the name up itself."""
        if not _is_dns_name(host):
            return None  # an IP address, a socket path, localhost or a malformed value
        try:
            found = await self._lookup(host, port)
        except OSError as exc:
            return await self._fallback(host, exc, public_dns)
        if not found:
            return await self._fallback(host, OSError("no addresses returned"), public_dns)
        self._remembered[host] = (found, self._clock() + _REMEMBER_SECONDS)
        return found

    async def _fallback(self, host: str, error: OSError, public_dns: bool) -> list[str] | None:
        remembered = self._remembered.get(host)
        now = self._clock()
        if remembered and remembered[1] > now:
            logger.info(
                "This machine's DNS could not find %s (%s); using the addresses that worked a moment ago.",
                host,
                error,
            )
            return remembered[0]
        if public_dns:
            for name, url, headers in PUBLIC_DNS_RESOLVERS:
                try:
                    found, ttl = await self._ask_public_dns(url, headers, host)
                except (httpx.HTTPError, ValueError) as exc:
                    logger.warning("%s could not look up %s: %s", name, host, exc)
                    continue
                if found:
                    self._remembered[host] = (found, now + ttl)
                    logger.warning(
                        "This machine's DNS could not find %s (%s); %s found %s.",
                        host,
                        error,
                        name,
                        ", ".join(found),
                    )
                    return found
        if remembered:
            logger.warning(
                "This machine's DNS could not find %s (%s); trying the last known addresses.", host, error
            )
            return remembered[0]
        return None

    async def _ask_public_dns(
        self, url: str, headers: dict[str, str], host: str
    ) -> tuple[list[str], float]:
        async with httpx.AsyncClient(timeout=_PUBLIC_DNS_TIMEOUT_SECONDS, transport=self._transport) as client:
            response = await client.get(url, params={"name": host, "type": "A"}, headers=headers)
            response.raise_for_status()
            payload = response.json()
        if not isinstance(payload, dict) or payload.get("Status") != 0:
            raise ValueError("the answer was not a successful DNS response")
        found: list[str] = []
        ttls: list[float] = []
        for answer in payload.get("Answer") or []:
            if not isinstance(answer, dict) or answer.get("type") != 1:
                continue  # skip the CNAME steps; keep IPv4 addresses (type 1)
            try:
                address = str(ipaddress.IPv4Address(str(answer.get("data", "")).strip()))
                ttl = float(answer.get("TTL", _MIN_TTL_SECONDS))
            except ValueError:
                continue
            if address not in found:
                found.append(address)
                ttls.append(ttl)
        ttl = min(max(min(ttls, default=_MIN_TTL_SECONDS), _MIN_TTL_SECONDS), _MAX_TTL_SECONDS)
        return found, ttl


def _is_dns_name(host: str) -> bool:
    if not host or host.lower() == "localhost" or not _HOST_NAME.match(host):
        return False
    try:
        ipaddress.ip_address(host)
    except ValueError:
        return True
    return False


# One resolver for the whole service, so remembered addresses outlive a single request.
default_address_resolver = DatabaseAddressResolver()
