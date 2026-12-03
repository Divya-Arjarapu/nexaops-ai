# Known limitations

| Limitation | Impact | Planned fix |
| --- | --- | --- |
| AI runs on the presenter's Mac in the free demo | Answers and processing work only while the Mac, Ollama, FastAPI and ngrok are running | Run Ollama or vLLM on a GPU node in the same private network |
| Free API instance sleeps after 15 idle minutes | ~1 minute cold start on the first request | Paid instance or a scheduled keep-alive within free-hour limits |
| No per-document access control | Every Member can retrieve every READY document | Document ACLs (groups from Entra) enforced in the retrieval SQL |
| PDF (text layer) and UTF-8 TXT only | Scanned PDFs, DOCX, Markdown are rejected | Add DOCX/Markdown extraction with tests; OCR as an optional step |
| CPU inference latency | Answers take seconds to tens of seconds on CPU | GPU inference; smaller model for simple questions |
| In-memory rate limits and demo sessions | Per instance; reset on restart | Shared store (Redis or PostgreSQL) when running more than one instance |
| Table-polling job queue | One worker per instance; polling cost | Fine at demo scale; a broker if throughput requires it |
| Originals stored in PostgreSQL in the cloud demo | Uses the 1 GB Neon allowance | Object storage (Azure Blob implementation exists; not free) |
| Vulnerability scans are report-only | A HIGH finding does not block a merge | Triage findings, then make HIGH/CRITICAL blocking |
| RAG quality not yet measured on an evaluation set | No retrieval hit-rate or citation-accuracy numbers to quote | 15–20 question evaluation set with expected sources and refusals |
| Local live database still on V1; 9 documents missing embeddings | Local data not on the new schema | Approved rehearsal and migration (see database-migrations.md) |
| Load not tested beyond a single user | Concurrency limits unknown | Small k6/Locust test against the demo within free-tier limits |
