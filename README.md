# HirePost

Developed by **faisal.dev** (Faisal Ali): [LinkedIn](https://www.linkedin.com/in/faisal-ali-877bb4219/), [GitHub](https://github.com/faisal-dev-ali), faisal.dev.ali@gmail.com

A web app for job applications: write a personalised email (with AI if you like), attach your resume, send it, and get reminded to follow up. Several people can use one server, each with a private workspace. Java 17, Spring Boot, no database.

## What it does

| Screen | |
|---|---|
| **Today** | Your reply rate, the road from applied to offer, follow-ups that are due, failed and waiting emails, a 14-day chart |
| **AI copilot** | A chat panel on every screen for follow-ups, interview practice, email wording and help with the app |
| **Compose** | **Write with AI** from a job description, live preview of the exact email, paste `Name <email>` to fill the form, send now, schedule, save a draft, or email a test to yourself |
| **Applications** | Searchable list and drag-and-drop board (Applied, Replied, Interview, Offer, Rejected, Closed), notes, full history of every email, CSV export |
| **Bulk send** | Paste lines or upload a CSV. Every row is checked first. One email per person, with a pause between them |
| **Templates** | Edit your application and follow-up wording with placeholders |
| **Resumes** | Upload several PDFs and choose one per email |
| **Settings** | Email account, your details, follow-up timing, daily limit, backup and restore, password and account |

Also: follow-ups sent as replies in the same thread, duplicate-address warning, do-not-contact flag, daily sending limit, preview mode, dark and light themes in three colours, works on a phone, `Ctrl/Cmd + K` to jump anywhere.

Changes made in the app apply to the next email. No restart or redeploy.

## Run it

```bash
mvn clean package
java -jar target/java-recruiter-outreach-2.0.0.jar
```

Open <http://localhost:6041/recruiter-outreach/>.

## Accounts

People open the page and choose **Create account** or **Sign in**. Each account has its own applications, templates, resumes, email login, daily limit and send queue. Nobody can see anyone else's.

**You, the owner.** The account whose address is `OWNER_EMAIL` (by default `SMTP_USERNAME`) is the only one that gets the project's resume, your wording, your signature and the SMTP password from the environment. Claim it in one of two ways:

- On your own computer, open the app and create an account with that address. The sign-up screen offers it. This only works from `localhost`.
- On a server, set `APP_PASSWORD`. Sign in with `OWNER_EMAIL` and that password.

**Everyone else** starts empty: neutral templates, no resume, and no email password. They upload their own PDF and enter their own app password in Settings. Their mail server must be a public one on port 587, 465, 25 or 2525 with encryption.

Sign-up is open to anyone who can reach the server. To limit that, set `SIGNUP_CODE` (people must type it) or `ALLOW_SIGNUP=false`.

There is no "forgot password" and email addresses are not verified. If someone forgets their password, stop the app, delete their line from the accounts file and start it again. They can then sign up afresh.

## First use

The app starts in **preview mode**: nothing is sent.

1. **Settings → Email account:** enter your address and a [Google App Password](https://myaccount.google.com/apppasswords) (needs 2-Step Verification). Press **Test connection**.
2. **Compose → Email a test to me** and check how it looks.
3. Switch **Preview mode** to **Live** (in the header).

Before your first follow-up to a real recruiter, send one test application and one follow-up to a second address of your own and check they land in one conversation.

## AI assistant (optional)

Everything else works without it. Each person connects their own model in **Settings → AI assistant**, or from the chat panel.

| Provider | Key from | Default model |
|---|---|---|
| Google Gemini | <https://aistudio.google.com/apikey> | `gemini-3.8-flash` |
| Groq | <https://console.groq.com/keys> | `openai/gpt-oss-120b` |
| Claude (Anthropic) | <https://console.anthropic.com/settings/keys> | `claude-sonnet-5-6` |
| OpenAI | <https://platform.openai.com/api-keys> | choose with **Load models** |
| Ollama, on your own computer (owner only) | no key | choose with **Load models** |

Model names change. If one is rejected, press **Load models** and pick another. Free tiers have daily limits, and some may use what you send to improve their products, so read the provider's terms.

**What the provider receives**

- *Write with AI:* the recipient's name, company and role, the job description you pasted, your name, title, "About you" and application template, and the current draft if you ask to improve it.
- *Chat:* your messages and the same details about you. With **Let the AI see my applications** ticked, also company, role, stage, dates and the recruiter's first name.
- Recruiter email addresses, phone numbers, notes, resume files and passwords are not added by the app. Text you type or paste yourself is sent as written.

The app never sends an email on the AI's say-so: you read the draft and press Send. Check every fact in it.

The API key is held in memory, is never returned to the browser or written to a backup, and is cleared by a restart. The owner can set it from the environment with `AI_PROVIDER` (`GEMINI`, `GROQ`, `ANTHROPIC`, `OPENAI` or `OLLAMA`), `AI_API_KEY` and `AI_MODEL`.

## Hosting it (Docker or cloud)

```bash
docker build -t outreach .
docker run -p 8080:80 -v outreach-data:/data \
  -e APP_PASSWORD='a-long-random-password' -e SIGNUP_CODE='share-this-with-friends' outreach
```

Then open <http://localhost:8080/recruiter-outreach/>.

- Serve it over **HTTPS only** on a public host. Passwords travel with each sign-in.
- Keep the `/data` volume, or every new container forgets the accounts.
- Run **one** instance. Workspaces live in that process's memory.
- Some free hosts block outgoing SMTP ports (25, 465, 587). Test connection will tell you.

## What is kept, and what a restart does

| | After a restart |
|---|---|
| Accounts: name, email, hashed password | **Kept**, in `outreach-users.tsv` |
| Applications, templates, settings, uploaded resumes, email app passwords, AI keys | **Cleared**. They live in memory |

A redeploy that replaces the disk clears the accounts file too, unless it is on a volume. Set `OUTREACH_USERS_FILE` to an empty value to keep accounts in memory as well.

- Each browser keeps a safety copy per account. After a restart, sign in and press **Restore**.
- **Settings → Download backup** gives you a file that also includes uploaded resumes.
- Passwords are never part of either. Enter the email app password again (the owner can set `SMTP_PASSWORD`).
- Restoring never sends anything. Emails that were scheduled or queued come back as not sent, for you to review.
- Scheduled emails only go out while the service is running.
- Everyone signs in again, because sessions are in memory.

The safety copy contains recruiter names and addresses. Turn it off in Settings on a shared computer.

## Environment variables

All optional on your own computer.

| Variable | Default | |
|---|---|---|
| `APP_PASSWORD` | empty | The owner's sign-in password. Set it on any server |
| `OWNER_EMAIL` | `SMTP_USERNAME` | Which account is the owner |
| `ALLOW_SIGNUP` | `true` | `false` stops new accounts |
| `SIGNUP_CODE` | empty | Invite code needed to sign up |
| `MAX_USERS` | `50` | Each resume upload uses memory, so keep this modest |
| `OUTREACH_USERS_FILE` | `outreach-users.tsv` (`/data/...` in Docker) | Accounts file |
| `SMTP_USERNAME` | project default | Owner's sender address |
| `SMTP_PASSWORD` or `SMTP_APP_PASSWORD` | empty | Owner's Google App Password |
| `SMTP_HOST`, `SMTP_PORT` | `smtp.gmail.com`, `587` | Owner's mail server |
| `OUTREACH_DRY_RUN` or `DRY_RUN` | `true` | `false` starts the owner in live mode |
| `OUTREACH_SENDER_NAME` or `SENDER_NAME` | `Faisal Ali` | |
| `OUTREACH_SENDER_TITLE`, `_PHONE`, `_LINKEDIN` | | Used in the owner's signature |
| `OUTREACH_RESUME_PATH` or `RESUME_PATH` | bundled PDF | Owner's resume |
| `OUTREACH_LOG_PATH` | `outreach-log.csv` | Owner's sends, previews and failures |
| `AI_PROVIDER`, `AI_API_KEY`, `AI_MODEL` | empty | Owner's AI assistant |
| `APP_TIMEZONE` | `Asia/Kolkata` | |
| `PORT`, `CONTEXT_PATH` | `6041`, `/recruiter-outreach` | |

## Template placeholders

`{{recruiterName}}` `{{firstName}}` `{{email}}` `{{company}}` `{{role}}` `{{senderName}}` `{{senderTitle}}` `{{phone}}` `{{linkedin}}` `{{github}}` `{{portfolio}}`

`{{role|Backend Engineer}}` uses the text after `|` when the value is empty. A line made only of empty placeholders is dropped. A misspelt placeholder blocks sending.

## API

The original endpoint still works:

```bash
curl -X POST http://localhost:6041/recruiter-outreach/api/outreach/send \
  -H 'Content-Type: application/json' \
  -d '{"recruiterName":"Priya","recruiterEmail":"priya@acme.com","companyName":"Acme"}'
```

It sends from the owner's workspace. Without `APP_PASSWORD` it works from `localhost`; with one, add `-H 'X-App-Password: ...'`. All other endpoints need a signed-in session. Swagger UI is at `/recruiter-outreach/swagger-ui.html` once you are signed in.

## Code layout

```
core/    all behaviour, plain Java with no framework (Accounts, Workspaces, AiService...)
config/  Spring wiring and the SMTP sender
web/     REST controllers, sign-in and access filter
resources/static/  the interface (plain HTML, CSS and JavaScript, no build step)
```

Run the tests with `mvn test`.

## Sending responsibly

Personalise each email, keep volumes small, and tick **Do not contact** for anyone who asks you to stop. Gmail applies its own sending limits and may restrict accounts that send many similar messages.
