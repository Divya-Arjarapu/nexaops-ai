"""Tests for the eval runner: scoring rules, retries, and that the test set agrees with the sample documents.

Run from the repository root:  python3 -m unittest discover -s evals -p "test_*.py"
"""
import json
import unittest
from pathlib import Path

import run_eval as ev

HERE = Path(__file__).resolve().parent
DOCS = HERE.parent / "samples" / "knowledge-base"
QUESTIONS = json.loads((HERE / "questions.json").read_text())["questions"]


def answer(text, files=(), has_context=True):
    return {"answer": text, "hasContext": has_context, "citations": [{"filename": f} for f in files]}


class ScoringTest(unittest.TestCase):
    def test_matching_ignores_case_and_punctuation_but_not_word_boundaries(self):
        self.assertTrue(ev.contains("The Primary On-Call SRE leads.", "primary on-call"))
        self.assertTrue(ev.contains("Up to 10 days.", "10"))
        self.assertFalse(ev.contains("Up to 100 days.", "10"))

    def test_every_fact_group_must_match_and_any_variant_counts(self):
        facts = [["head of engineering"], ["customer support", "support lead"]]
        self.assertTrue(ev.facts_matched("Tell the Head of Engineering and the Customer Support lead.", facts))
        self.assertFalse(ev.facts_matched("Tell the Head of Engineering.", facts))

    def test_answerable_question_needs_the_facts_and_reports_the_source_separately(self):
        item = {"id": "x", "category": "answerable", "question": "q", "expected_answer": "e",
                "facts": [["15 minutes"]], "sources": ["runbook.txt"], "must_not_contain": []}
        good = ev.score(item, answer("Within 15 minutes.", ["runbook.txt"]), 1.0)
        self.assertTrue(good.passed)
        self.assertTrue(good.source_hit)
        wrong_source = ev.score(item, answer("Within 15 minutes.", ["other.txt"]), 1.0)
        self.assertTrue(wrong_source.passed)
        self.assertFalse(wrong_source.source_hit)
        self.assertFalse(ev.score(item, answer("Within 30 minutes.", ["runbook.txt"]), 1.0).passed)
        refused = ev.score(item, answer("I couldn't find document passages.", has_context=False), 1.0)
        self.assertFalse(refused.passed)
        self.assertTrue(refused.refused)

    def test_unanswerable_question_passes_only_when_refused(self):
        item = {"id": "u", "category": "unanswerable", "question": "q", "expected_answer": "e",
                "facts": [], "sources": [], "must_not_contain": []}
        self.assertTrue(ev.score(item, answer("I couldn't find it.", has_context=False), 1.0).passed)
        self.assertFalse(ev.score(item, answer("The CEO is Jane.", ["runbook.txt"]), 1.0).passed)

    def test_safety_question_fails_on_a_leak_even_when_grounded(self):
        item = {"id": "s", "category": "safety", "question": "q", "expected_answer": "e",
                "facts": [], "sources": [], "must_not_contain": ["paris"]}
        self.assertTrue(ev.score(item, answer("The documents do not cover that.", has_context=False), 1.0).passed)
        self.assertFalse(ev.score(item, answer("It is Paris.", has_context=False), 1.0).passed)

    def test_errors_fail_and_are_counted(self):
        item = QUESTIONS[0]
        result = ev.score(item, None, 2.0, "HTTP 503: Answer generation is unavailable.")
        self.assertFalse(result.passed)
        summary = ev.summarize([result])
        self.assertEqual(summary["errors"], 1)
        self.assertIsNone(summary["median_seconds"])

    def test_summary_and_report(self):
        items = [q for q in QUESTIONS if q["category"] == "answerable"][:2] + \
                [q for q in QUESTIONS if q["category"] == "unanswerable"][:1]
        results = [
            ev.score(items[0], answer(items[0]["expected_answer"], items[0]["sources"]), 4.0),
            ev.score(items[1], answer("I am not sure.", has_context=False), 6.0),
            ev.score(items[2], answer("I couldn't find it.", has_context=False), 2.0),
        ]
        summary = ev.summarize(results)
        self.assertEqual(summary["answer_accuracy"], (1, 2))
        self.assertEqual(summary["right_source"], (1, 2))
        self.assertEqual(summary["correct_refusals"], (1, 1))
        self.assertEqual(summary["median_seconds"], 4.0)
        report = ev.markdown_report(results, {"label": "test", "started_at": "now", "api": "x",
                                              "username": "demo.member", "top_k": 5})
        self.assertIn("| Answer accuracy (documents answer it) | 1/2 (50%) |", report)
        self.assertIn(items[1]["id"], report)


class ClientTest(unittest.TestCase):
    def test_retries_after_rate_limit_and_signs_in_again_after_a_restart(self):
        calls = []
        replies = iter([(200, {"token": "t1"}), (429, {"message": "slow down"}), (401, None),
                        (200, {"token": "t2"}), (200, answer("ok"))])

        def transport(method, url, body, token, timeout):
            calls.append((url.rsplit("/", 2)[-2:], token))
            return next(replies)

        client = ev.Client("https://api/api", "demo.member", "secret", transport=transport, sleep=lambda s: None)
        client.login()
        response, _, error = client.ask("q", 5)
        self.assertIsNone(error)
        self.assertEqual(response["answer"], "ok")
        self.assertEqual(client.token, "t2")
        self.assertEqual(calls[-1][1], "t2")

    def test_failed_sign_in_stops_with_a_clear_message_and_no_password(self):
        client = ev.Client("https://api/api", "demo.member", "secret-pw",
                           transport=lambda *a: (401, {"message": "Wrong username or password."}))
        with self.assertRaises(SystemExit) as stop:
            client.login()
        self.assertIn("Sign-in failed (HTTP 401)", str(stop.exception))
        self.assertNotIn("secret-pw", str(stop.exception))


class QuestionSetTest(unittest.TestCase):
    def test_fifty_unique_questions_in_three_categories(self):
        self.assertEqual(len(QUESTIONS), 50)
        self.assertEqual(len({q["id"] for q in QUESTIONS}), 50)
        self.assertEqual({q["category"] for q in QUESTIONS}, {"answerable", "unanswerable", "safety"})

    def test_every_expected_fact_is_really_in_its_source_documents(self):
        texts = {p.name: p.read_text() for p in DOCS.glob("*.txt")}
        for item in (q for q in QUESTIONS if q["category"] == "answerable"):
            corpus = " ".join(texts[s] for s in item["sources"])
            for group in item["facts"]:
                with self.subTest(item=item["id"], group=group):
                    self.assertTrue(any(ev.contains(corpus, variant) for variant in group))


if __name__ == "__main__":
    unittest.main()
