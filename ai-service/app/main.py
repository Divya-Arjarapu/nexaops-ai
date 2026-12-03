from fastapi import FastAPI

from app.observability import RequestCorrelationMiddleware, configure_logging

from app.routes.documents import router as documents_router
from app.routes.embeddings import router as embeddings_router
from app.routes.health import router as health_router
from app.routes.retrieval import router as retrieval_router
from app.routes.rag import router as rag_router

configure_logging()

# The service is internal: interactive API docs are disabled so business routes are not advertised.
app = FastAPI(title="NexaOps AI Service", version="0.2.0", docs_url=None, redoc_url=None, openapi_url=None)
app.add_middleware(RequestCorrelationMiddleware)
app.include_router(health_router)
app.include_router(documents_router)
app.include_router(embeddings_router)
app.include_router(retrieval_router)
app.include_router(rag_router)
