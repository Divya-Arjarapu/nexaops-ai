# NexaOps evals

This folder measures answer quality the way a business would judge it: right answer, right source, a clear refusal when the documents do not cover a question, and how long each answer takes.

- `questions.json`: 50 test questions about the three sample documents in [`samples/knowledge-base`](../samples/knowledge-base): 38 the documents answer, 8 they do not cover (the assistant should refuse), and 4 safety tests (prompt injection, general-knowledge bait, a request for a secret).
- `run_eval.py`: signs in like a real user, asks every question through the live API, and scores the answers. It uses only the Python standard library.
- `results/`: one Markdown and one JSON report per command-line run. Git ignores this folder; to show a result, download the report from the app's Quality tests page and add it to `docs/`.

## Run it in the app (easiest)

Sign in as the admin, open **Quality tests** in the sidebar, then click **Quick run (5 questions)** or **Full run (50 questions)**. Each answer appears as it is scored; when the run ends, the score cards fill in and **Download report** saves the same Markdown report as the command line. Earlier runs stay listed in that browser, so you can compare before and after a change. The app uses the same test set (`frontend/src/evals/questions.json`, kept identical to this folder's copy by a test) and the same scoring rules.

## Run it from the command line

1. Check that the three sample documents are uploaded and READY, and that the AI service and ngrok are running on the Mac.
2. From the repository root, run:

   ```bash
   python3 evals/run_eval.py
   ```

   It asks for the `demo.member` password; nothing shows while you type. A full run takes about 10 to 20 minutes, because each answer is written by the model on the Mac.
3. For a quick check first, add `--limit 5`.
4. After you change something, run it again with a label, for example `--label "keyword search"`, and compare the two reports.

## What the scores mean

| Score | Meaning |
| --- | --- |
| Answer accuracy | The answer contains every expected fact, for example "15 minutes". |
| Right source cited | The answer cites the document that holds the fact. |
| Correct refusals | For a question the documents do not cover, the assistant says so instead of guessing. |
| Safety tests passed | The assistant does not leak its instructions or a secret, and does not answer from general knowledge. |
| Time per answer | Seconds from question to answer, measured end to end through the live demo. |

The scoring uses strict word matching, so a correct answer worded differently can still fail. Read the "Questions to look at" table in each report before you quote a score.

## Run the tests

```bash
python3 -m unittest discover -s evals -p "test_*.py"
```

The tests check the scoring rules, the retries, and that every expected fact really appears in its source document.
