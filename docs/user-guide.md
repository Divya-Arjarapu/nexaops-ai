# User guide (Members)

NexaOps AI answers questions from your company's approved documents and shows where each answer came from.
If the documents do not cover a question, it says so instead of guessing.

## Sign in

| You are | How to sign in |
| --- | --- |
| An employee | **Sign in with Microsoft** using your company account. Your role (Member or Admin) is assigned by your administrator in Microsoft Entra. |
| A reviewer of the public demo | **Demo access** with the demo Member credentials listed in the project README. Demo accounts are labelled as such everywhere in the app. |

The public demo runs on free hosting: the first page load after a quiet period can take about a minute while the
server wakes up. AI answers work only while the presenter's AI machine is online.

## Ask a question (AI Assistant)

1. Type a question in plain English, for example *"How many days of annual leave do new employees get?"*
2. Read the answer. Citations such as **[S1]** point to the passages used; each lists the file name and page.
3. If the answer says the documents do not contain enough information, rephrase or ask an administrator to add the
   missing document. NexaOps will not invent an answer.

Good questions name the topic and the situation (*"leave carry-over for employees on probation"*), not just one word.

## Search passages (Knowledge base)

Open **Knowledge base**, choose **Search passages** and enter a query to see the most similar passages with their
similarity scores. Use **Answer with sources** in the same view for a grounded answer.

## Add documents

Members can upload documents they are allowed to share company-wide.

- Supported: **PDF** (with a text layer) and **UTF-8 plain text (.txt)**. Scanned PDFs without text are rejected.
- Up to five files at a time; each file within the size limit shown on screen (5 MB on the public demo).
- Uploading the same content again is detected by its SHA-256 fingerprint; no duplicate passages are created.
- Status moves from **Uploaded** to **Processing** to **Ready**. Only Ready documents are searchable.

Never upload passwords, personal data or anything you would not show every employee.

## What Members cannot do

Deleting documents, retrying failed processing, viewing the audit trail and system diagnostics are Admin-only.
The server enforces this; hiding buttons in the browser is only for convenience.

## Privacy

Your questions and the answers are **not stored**. The audit trail records that a question was asked, its length,
how long it took and how many citations it had, never its text.
