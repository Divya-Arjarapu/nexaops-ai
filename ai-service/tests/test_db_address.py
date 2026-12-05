import asyncio
import logging
import socket

import httpx

from app.config import Settings
from app.db_address import DatabaseAddressResolver
from app.routes.retrieval import get_vector_store

HOST = "ep-test-123.c-5.ap-southeast-1.aws.neon.tech"


def _google_answer(*addresses, ttl=300):
    answers = [{"name": HOST + ".", "type": 5, "TTL": ttl, "data": "c-5.ap-southeast-1.aws.neon.tech."}]
    answers += [{"name": "c-5.ap-southeast-1.aws.neon.tech.", "type": 1, "TTL": ttl, "data": a} for a in addresses]
    return {"Status": 0, "Answer": answers}


class Clock:
    def __init__(self):
        self.now = 1000.0

    def __call__(self):
        return self.now


class Lookup:
    """Stands in for this machine's DNS: plays back answers or failures in order."""

    def __init__(self, *results):
        self.results = list(results)
        self.calls = 0

    async def __call__(self, host, port):
        self.calls += 1
        result = self.results.pop(0) if self.results else socket.gaierror(8, "nodename nor servname provided")
        if isinstance(result, Exception):
            raise result
        return result


def _public_dns(handler):
    requests = []

    def record(request):
        requests.append(request)
        return handler(request)

    return httpx.MockTransport(record), requests


def _not_found():
    return socket.gaierror(8, "nodename nor servname provided, or not known")


def test_normal_lookup_is_used_when_it_works():
    transport, requests = _public_dns(lambda request: httpx.Response(500))
    resolver = DatabaseAddressResolver(lookup=Lookup(["54.255.3.74", "2406:da18::1"]), transport=transport)

    assert asyncio.run(resolver.addresses(HOST, 5432)) == ["54.255.3.74", "2406:da18::1"]
    assert requests == []


def test_failed_lookup_reuses_addresses_that_just_worked_without_asking_public_dns():
    transport, requests = _public_dns(lambda request: httpx.Response(500))
    clock = Clock()
    lookup = Lookup(["54.255.3.74"], _not_found())
    resolver = DatabaseAddressResolver(lookup=lookup, transport=transport, clock=clock)

    asyncio.run(resolver.addresses(HOST, 5432))
    clock.now += 120
    assert asyncio.run(resolver.addresses(HOST, 5432)) == ["54.255.3.74"]
    assert requests == []
    assert lookup.calls == 2


def test_failed_lookup_asks_google_public_dns_and_keeps_only_ipv4_addresses(caplog):
    def google(request):
        assert request.url.host == "dns.google"
        assert request.url.params["name"] == HOST
        assert request.url.params["type"] == "A"
        return httpx.Response(200, json=_google_answer("54.255.3.74", "47.131.202.219", "not-an-ip"))

    transport, requests = _public_dns(google)
    resolver = DatabaseAddressResolver(lookup=Lookup(_not_found()), transport=transport)
    with caplog.at_level(logging.WARNING, logger="nexaops.retrieval"):
        assert asyncio.run(resolver.addresses(HOST, 5432)) == ["54.255.3.74", "47.131.202.219"]

    assert len(requests) == 1
    assert "Google public DNS found 54.255.3.74, 47.131.202.219" in caplog.text
    assert "nodename nor servname provided" in caplog.text


def test_cloudflare_is_asked_when_google_fails():
    def answer(request):
        if request.url.host == "dns.google":
            return httpx.Response(503)
        assert request.headers["accept"] == "application/dns-json"
        return httpx.Response(200, json=_google_answer("18.136.225.198"))

    transport, requests = _public_dns(answer)
    resolver = DatabaseAddressResolver(lookup=Lookup(_not_found()), transport=transport)

    assert asyncio.run(resolver.addresses(HOST, 5432)) == ["18.136.225.198"]
    assert [r.url.host for r in requests] == ["dns.google", "cloudflare-dns.com"]


def test_public_dns_answers_are_reused_for_their_time_to_live():
    clock = Clock()
    transport, requests = _public_dns(lambda request: httpx.Response(200, json=_google_answer("54.255.3.74", ttl=300)))
    resolver = DatabaseAddressResolver(
        lookup=Lookup(_not_found(), _not_found(), _not_found()), transport=transport, clock=clock
    )

    asyncio.run(resolver.addresses(HOST, 5432))
    clock.now += 200
    asyncio.run(resolver.addresses(HOST, 5432))
    assert len(requests) == 1
    clock.now += 200
    asyncio.run(resolver.addresses(HOST, 5432))
    assert len(requests) == 2


def test_older_addresses_are_tried_when_public_dns_is_unreachable_too():
    clock = Clock()
    transport, _ = _public_dns(lambda request: (_ for _ in ()).throw(httpx.ConnectError("blocked")))
    resolver = DatabaseAddressResolver(
        lookup=Lookup(["54.255.3.74"], _not_found()), transport=transport, clock=clock
    )

    asyncio.run(resolver.addresses(HOST, 5432))
    clock.now += 3600
    assert asyncio.run(resolver.addresses(HOST, 5432)) == ["54.255.3.74"]


def test_nothing_is_invented_when_every_lookup_fails_or_public_dns_is_switched_off():
    transport, requests = _public_dns(lambda request: httpx.Response(200, json={"Status": 3}))
    resolver = DatabaseAddressResolver(lookup=Lookup(_not_found(), _not_found()), transport=transport)

    assert asyncio.run(resolver.addresses(HOST, 5432)) is None
    assert len(requests) == 2
    assert asyncio.run(resolver.addresses(HOST, 5432, public_dns=False)) is None
    assert len(requests) == 2


def test_addresses_local_hosts_and_bad_values_are_left_to_the_driver():
    lookup = Lookup()
    resolver = DatabaseAddressResolver(lookup=lookup)

    for host in ("127.0.0.1", "::1", "localhost", "/tmp/.s.PGSQL.5432", "postgresql://user@host/db", ""):
        assert asyncio.run(resolver.addresses(host, 5432)) is None
    assert lookup.calls == 0


def test_public_dns_fallback_setting_defaults_on_and_can_be_switched_off(monkeypatch):
    monkeypatch.delenv("RETRIEVAL_DB_PUBLIC_DNS_FALLBACK", raising=False)
    assert Settings.from_environment().retrieval_db_public_dns_fallback is True
    for value, expected in (("false", False), ("OFF", False), ("0", False), ("true", True), ("yes", True)):
        monkeypatch.setenv("RETRIEVAL_DB_PUBLIC_DNS_FALLBACK", value)
        settings = Settings.from_environment()
        assert settings.retrieval_db_public_dns_fallback is expected
        assert get_vector_store(settings)._public_dns_fallback is expected
