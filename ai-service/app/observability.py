"""Request correlation and structured JSON logging for the AI service.

The Java backend forwards its X-Request-Id on every internal call, so one user request can be traced across
Spring Boot and FastAPI logs. Log lines never include tokens, prompts, document text or answers.
"""

import contextvars
import json
import logging
import re
import sys
import time
import uuid
from datetime import datetime, timezone

from starlette.middleware.base import BaseHTTPMiddleware
from starlette.requests import Request

REQUEST_ID_HEADER = "X-Request-Id"
_SAFE_ID = re.compile(r"^[A-Za-z0-9._:-]{8,64}$")
request_id_var: contextvars.ContextVar[str | None] = contextvars.ContextVar("request_id", default=None)


def accept_or_create(candidate: str | None) -> str:
    if candidate and _SAFE_ID.fullmatch(candidate):
        return candidate
    return str(uuid.uuid4())


class JsonFormatter(logging.Formatter):
    def format(self, record: logging.LogRecord) -> str:
        entry = {
            "@timestamp": datetime.fromtimestamp(record.created, tz=timezone.utc).isoformat(),
            "log.level": record.levelname,
            "service.name": "nexaops-ai-service",
            "log.logger": record.name,
            "message": record.getMessage(),
            "requestId": request_id_var.get(),
        }
        for key in ("http.method", "url.path", "http.status", "durationMs"):
            value = getattr(record, key.replace(".", "_"), None)
            if value is not None:
                entry[key] = value
        if record.exc_info:
            entry["error.type"] = record.exc_info[0].__name__ if record.exc_info[0] else None
        return json.dumps(entry, ensure_ascii=False)


def configure_logging() -> None:
    root = logging.getLogger()
    if any(isinstance(handler.formatter, JsonFormatter) for handler in root.handlers):
        return
    handler = logging.StreamHandler(sys.stdout)
    handler.setFormatter(JsonFormatter())
    root.addHandler(handler)
    root.setLevel(logging.INFO)


access_logger = logging.getLogger("nexaops.access")


class RequestCorrelationMiddleware(BaseHTTPMiddleware):
    async def dispatch(self, request: Request, call_next):
        request_id = accept_or_create(request.headers.get(REQUEST_ID_HEADER))
        token = request_id_var.set(request_id)
        started = time.perf_counter()
        status = 500
        try:
            response = await call_next(request)
            status = response.status_code
            response.headers[REQUEST_ID_HEADER] = request_id
            return response
        finally:
            duration_ms = round((time.perf_counter() - started) * 1000)
            access_logger.info(
                "%s %s -> %s in %s ms",
                request.method,
                request.url.path,
                status,
                duration_ms,
                extra={
                    "http_method": request.method,
                    "url_path": request.url.path,
                    "http_status": status,
                    "durationMs": duration_ms,
                },
            )
            request_id_var.reset(token)
