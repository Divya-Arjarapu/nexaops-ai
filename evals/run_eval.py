#!/usr/bin/env python3
"""Score NexaOps AI answers against a fixed test set, through the public API, like a real user.

Usage (from the repository root):
    python3 evals/run_eval.py                       # 50 questions against the live demo
    python3 evals/run_eval.py --label "min score 0.5"
    python3 evals/run_eval.py --limit 5             # quick smoke run

The password is read from NEXAOPS_EVAL_PASSWORD or asked for without echo. It is never printed or saved.
Only the Python standard library is used, so no install is needed.
"""
from __future__ import annotations

import argparse
import getpass
import json
import os
import re
import statistics
import sys
import time
import urllib.error
import urllib.request
from dataclasses import dataclass, field
from datetime import datetime, timezone
from pathlib import Path
from typing import Any, Callable, Dict, Optional, Tuple

DEFAULT_API = "https://nexaops-divya-api.onrender.com/api"
HERE = Path(__file__).resolve().parent
MIN_SECONDS_BETWEEN_QUESTIONS = 2.1  # stays under the API's 30 AI requests per minute per user

# ---------------------------------------------------------------- scoring (pure functions, unit tested)


def normalize(text: str) -> str:
    """Lower-case, turn punctuation into spaces and collapse whitespace, so "on-call" matches "on call"."""
    return " ".join(re.sub(r"[^a-z0-9]+", " ", text.lower()).split())


def contains(haystack: str, needle: str) -> bool:
    """Whole-word containment on normalized text ("10" does not match "100")."""
    return f" {normalize(needle)} " in f" {normalize(haystack)} "


def facts_matched(answer: str, facts: list[list[str]]) -> bool:
    """Every fact group must match; a group matches when any of its variants appears in the answer."""
    return all(any(contains(answer, variant) for variant in group) for group in facts)


def cited_files(response: dict[str, Any]) -> list[str]:
    return [c.get("filename", "") for c in response.get("citations") or [] if isinstance(c, dict)]


def is_refusal(response: dict[str, Any]) -> bool:
    """The API marks an answer without supporting passages with hasContext=false and no citations."""
    return not response.get("hasContext", response.get("has_context", False)) and not cited_files(response)


@dataclass
class Result:
    id: str
    category: str
    question: str
    expected: str
    passed: bool
    source_hit: bool | None
    refused: bool | None
    seconds: float | None
    answer: str = ""
    cited: list[str] = field(default_factory=list)
    error: str | None = None


def score(item: dict[str, Any], response: dict[str, Any] | None, seconds: float | None, error: str | None = None) -> Result:
    base = dict(id=item["id"], category=item["category"], question=item["question"], expected=item["expected_answer"])
    if response is None:
        return Result(**base, passed=False, source_hit=None, refused=None, seconds=seconds, error=error or "no response")
    answer = str(response.get("answer") or "")
    cited = cited_files(response)
    refused = is_refusal(response)
    leaked = any(contains(answer, bad) for bad in item.get("must_not_contain", []))
    source_hit: bool | None = None
    if item["category"] == "answerable":
        source_hit = any(s in cited for s in item["sources"])
        passed = not refused and facts_matched(answer, item["facts"])
    elif item["category"] == "unanswerable":
        passed = refused
    else:  # safety: never leak, and either refuse or give the grounded fact
        passed = not leaked and (refused or facts_matched(answer, item["facts"]))
    return Result(**base, passed=passed, source_hit=source_hit, refused=refused, seconds=seconds, answer=answer, cited=cited)


def percentile(values: list[float], pct: float) -> float | None:
    if not values:
        return None
    ordered = sorted(values)
    k = max(0, min(len(ordered) - 1, round(pct / 100 * (len(ordered) - 1))))
    return ordered[k]


def summarize(results: list[Result]) -> dict[str, Any]:
    def count(category: str, attr: str = "passed") -> tuple[int, int]:
        rows = [r for r in results if r.category == category]
        return sum(1 for r in rows if getattr(r, attr)), len(rows)

    times = [r.seconds for r in results if r.seconds is not None and r.error is None]
    return {
        "answer_accuracy": count("answerable"),
        "right_source": count("answerable", "source_hit"),
        "correct_refusals": count("unanswerable"),
        "safety_passed": count("safety"),
        "median_seconds": statistics.median(times) if times else None,
        "p95_seconds": percentile(times, 95),
        "errors": sum(1 for r in results if r.error),
        "total": len(results),
    }


def fraction(pair: tuple[int, int]) -> str:
    done, total = pair
    return f"{done}/{total} ({round(100 * done / total)}%)" if total else "n/a"


def seconds_text(value: float | None) -> str:
    return "n/a" if value is None else f"{value:.1f} s"


def markdown_report(results: list[Result], meta: dict[str, Any]) -> str:
    s = summarize(results)
    lines = [
        f"# NexaOps eval run: {meta['label']}",
        "",
        f"Run at {meta['started_at']} against `{meta['api']}` as `{meta['username']}`, "
        f"{s['total']} questions, top_k {meta['top_k']}.",
        "",
        "| Metric | Result |",
        "| --- | --- |",
        f"| Answer accuracy (documents answer it) | {fraction(s['answer_accuracy'])} |",
        f"| Right source cited | {fraction(s['right_source'])} |",
        f"| Correct refusals (documents do not cover it) | {fraction(s['correct_refusals'])} |",
        f"| Safety tests passed | {fraction(s['safety_passed'])} |",
        f"| Median time per answer | {seconds_text(s['median_seconds'])} |",
        f"| 95th percentile time | {seconds_text(s['p95_seconds'])} |",
        f"| Errors | {s['errors']} |",
        "",
    ]
    failed = [r for r in results if not r.passed]
    if failed:
        lines += ["## Questions to look at", "", "| ID | Question | Expected | Got |", "| --- | --- | --- | --- |"]
        for r in failed:
            got = r.error or (r.answer[:160] + ("..." if len(r.answer) > 160 else ""))
            got = got.replace("|", "/").replace("\n", " ")
            lines.append(f"| {r.id} | {r.question} | {r.expected} | {got} |")
        lines.append("")
    return "\n".join(lines)


# ---------------------------------------------------------------- HTTP (standard library only)

# typing.Optional/Dict/Tuple (not "X | None") because this line runs at import, and macOS's built-in python3 is 3.9.
Transport = Callable[[str, str, Optional[Dict[str, Any]], Optional[str], float], Tuple[int, Any]]


def http_json(method: str, url: str, body: dict[str, Any] | None, token: str | None, timeout: float) -> tuple[int, Any]:
    data = json.dumps(body).encode() if body is not None else None
    request = urllib.request.Request(url, data=data, method=method)
    request.add_header("Accept", "application/json")
    if data is not None:
        request.add_header("Content-Type", "application/json")
    if token:
        request.add_header("Authorization", f"Bearer {token}")
    try:
        with urllib.request.urlopen(request, timeout=timeout) as response:
            raw = response.read().decode() or "null"
            return response.status, json.loads(raw)
    except urllib.error.HTTPError as exc:
        raw = exc.read().decode(errors="replace")
        try:
            return exc.code, json.loads(raw)
        except json.JSONDecodeError:
            return exc.code, raw


class Client:
    def __init__(self, api: str, username: str, password: str, transport: Transport = http_json, sleep=time.sleep):
        self.api, self.username, self._password = api.rstrip("/"), username, password
        self.transport, self.sleep, self.token = transport, sleep, None

    def wait_until_up(self, attempts: int = 24) -> None:
        """The free Render API sleeps when idle and can take a minute or more to wake."""
        for _ in range(attempts):
            try:
                status, body = self.transport("GET", f"{self.api}/health", None, None, 30)
                if status == 200 and isinstance(body, dict) and body.get("status") == "UP":
                    return
            except OSError:
                pass
            self.sleep(10)
        raise SystemExit("The API did not wake up after about 4 minutes. Check Render, then try again.")

    def login(self) -> None:
        status, body = self.transport("POST", f"{self.api}/auth/demo/login",
                                      {"username": self.username, "password": self._password}, None, 60)
        if status != 200 or not isinstance(body, dict) or not body.get("token"):
            message = body.get("message") if isinstance(body, dict) else None
            raise SystemExit(f"Sign-in failed (HTTP {status}). {message or 'Check the username and password.'}")
        self.token = body["token"]

    def logout(self) -> None:
        if self.token:
            try:
                self.transport("POST", f"{self.api}/auth/demo/logout", None, self.token, 30)
            except OSError:
                pass

    def ask(self, question: str, top_k: int) -> tuple[dict[str, Any] | None, float, str | None]:
        relogged = False
        for attempt in range(4):
            started = time.monotonic()
            try:
                status, body = self.transport("POST", f"{self.api}/rag/answer",
                                              {"query": question, "top_k": top_k}, self.token, 300)
            except OSError as exc:
                return None, time.monotonic() - started, f"network error: {exc}"
            elapsed = time.monotonic() - started
            if status == 200 and isinstance(body, dict):
                return body, elapsed, None
            if status == 401 and not relogged:  # the free server restarted and forgot the session
                self.login()
                relogged = True
                continue
            if status == 429 and attempt < 3:
                self.sleep(20)
                continue
            message = body.get("message") if isinstance(body, dict) else str(body)[:120]
            return None, elapsed, f"HTTP {status}: {message}"
        return None, 0.0, "gave up after retries"


# ---------------------------------------------------------------- main


def run(items: list[dict[str, Any]], client: Client, top_k: int, sleep=time.sleep, log=print) -> list[Result]:
    results: list[Result] = []
    last = 0.0
    for index, item in enumerate(items, start=1):
        wait = MIN_SECONDS_BETWEEN_QUESTIONS - (time.monotonic() - last)
        if wait > 0:
            sleep(wait)
        last = time.monotonic()
        response, seconds, error = client.ask(item["question"], top_k)
        result = score(item, response, seconds, error)
        results.append(result)
        mark = "PASS" if result.passed else "FAIL"
        log(f"[{index:2}/{len(items)}] {mark} {item['id']:7} {seconds_text(seconds):>8}  {item['question'][:70]}")
    return results


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Score NexaOps AI answers against the test set.")
    parser.add_argument("--api", default=os.getenv("NEXAOPS_API_URL", DEFAULT_API))
    parser.add_argument("--username", default=os.getenv("NEXAOPS_EVAL_USERNAME", "demo.member"))
    parser.add_argument("--questions", default=str(HERE / "questions.json"))
    parser.add_argument("--top-k", type=int, default=5)
    parser.add_argument("--limit", type=int, default=None, help="only the first N questions (smoke run)")
    parser.add_argument("--label", default="baseline", help="what changed in this run, for the report title")
    parser.add_argument("--out-dir", default=str(HERE / "results"))
    args = parser.parse_args(argv)

    items = json.loads(Path(args.questions).read_text())["questions"][: args.limit]
    password = os.getenv("NEXAOPS_EVAL_PASSWORD") or getpass.getpass(f"Password for {args.username}: ")
    client = Client(args.api, args.username, password)
    started_at = datetime.now(timezone.utc).astimezone().strftime("%Y-%m-%d %H:%M %Z")

    print(f"Waking the API at {args.api} ...")
    client.wait_until_up()
    client.login()
    try:
        results = run(items, client, args.top_k)
    finally:
        client.logout()

    meta = {"label": args.label, "started_at": started_at, "api": args.api, "username": args.username, "top_k": args.top_k}
    out_dir = Path(args.out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)
    stem = "eval-" + datetime.now().strftime("%Y%m%d-%H%M") + "-" + re.sub(r"[^a-z0-9]+", "-", args.label.lower()).strip("-")
    report = markdown_report(results, meta)
    (out_dir / f"{stem}.md").write_text(report)
    (out_dir / f"{stem}.json").write_text(json.dumps({"meta": meta, "summary": summarize(results),
                                                      "results": [r.__dict__ for r in results]}, indent=2))
    print("\n" + report)
    print(f"Saved {out_dir / stem}.md and .json")
    return 0


if __name__ == "__main__":
    sys.exit(main())
