# FeedBucket Android — SPEC-TRIAGE v1 (Jev-Powered Signal/Noise Triage, Ranking, Taste Loop, Checks & Story Dedupe)

Status: v1 — drafted 2026-12-04 on `feedbucket-native` (baseline `13305b8d`, `feedbucket-v0.2.0`).
Authority order: `docs/APPROVED-DIRECTION.md` (D#) > `docs/SPEC-v1.md` v1.1 (S#) > `docs/SPEC-EXTRACT-v1.md` (E#) > this spec (T#) > wave implementation plan (`docs/plans/IMPLEMENTATION-TRIAGE.md`, to follow). Every binding decision below is numbered (`T#`). Implementation waves cite `T#`/`E#`/`S#`; they must not re-decide them. Where this spec amends an S# decision or lifts a D13 deferral, the amendment is registered in **T32** per the `SPEC-v1` §15 process.
Evidence: every claim about existing code was verified on 2026-12-04 in `/home/jason/projects/feedbucket-android` at `13305b8d` (`feedbucket-v0.2.0`, Room schema v11; paths under `app/src/main/java/me/ash/reader/` unless noted). Design ideas are adapted for a local-first Android reader from [kogakure/hotaru](https://github.com/kogakure/hotaru) and TypeSafe's **Jev** structured decision model on OpenRouter.

---

## 0. Scope

**IN scope (six serial, independently shippable waves `T1`–`T6`):**
1. **Wave T1 — Shared AI Transport, Jev Decisions Client & Cost Ledger:** OpenRouter Decisions API client (`POST /api/alpha/decisions`, `~typesafe/jev-latest`), automatic structured-JSON chat fallback (for OpenAI/LAN Ollama endpoints and Jev alpha outages), unified Room cost ledger (`ai_call_log`), hard monthly USD budget enforcement, and the single consolidated Room migration `v11 → v12` (`MIGRATION_11_12`).
2. **Wave T2 — The Gate + Signal / Facts / Hype Scoring Pipeline:** Single-call Jev triage (`worth`, `signal`, `facts`, `hype`), free `<50`-char teaser rule, per-feed **Always show** bypass, live local re-thresholding, `TriageWorker` chained after `ReaderWorker` and before `DownloadWorker`, non-destructive **Filtered** view, and opt-in (default OFF) list-row score display.
3. **Wave T3 — "For You" Ranking, Score Sorting/Bounds & Explainable "Why?":** Single-source Kotlin `RankCalculator` integrated into `ListGeneration` snapshot rolling, sort modes (`Newest`, `Oldest`, `For You`, `Signal`, `Facts`, `Least Hype`), score bounds, per-feed weight (`0.25..2.0`), ranking factor sliders (`0×..3×`) + freshness half-life (`6h..7d`), and tappable **"Why?"** breakdown sheet.
4. **Wave T4 — Closed-Loop Taste Feedback & Undoable Reviews:** Per-article *More/Less of this* votes (with optional reason: *Not my topic*, *Bad source*, *Clickbait*) + optional *Signal/Facts/Hype* labels; live injection of up to 8 recent varied `taste_examples` into Jev/fallback prompts; deterministic zero-AI daily Taste Reviews that nudge feed weights, propose larger shifts, track AI-vs-label agreement, and log every change with one-tap Undo.
5. **Wave T5 — Custom User Checks:** Up to 10 user-defined questions (`yesno`, `scale`, `choice`) piggybacked on the exact same Jev Gate call (near-zero marginal cost), with `_applies` relevance gating, question fingerprinting, 4 starter templates, and a 10-article live preview before saving.
6. **Wave T6 — Non-Destructive Story Dedupe:** 3-tier duplicate clustering (canonical URL match → local `article_fts` title shortlist → Jev `same`/`sufficient` confirmation), visual story collapse (`+N sources`) onto the earliest visible article, Story Coverage sheet with one-tap **Split from story**, and `log2(storySize)` boost in *For You*.

**OUT of scope (binding):**
- **AI Keywords & Topic grouping:** Explicitly **deferred** as a future optional add-on (see **T26**). Hotaru's keyword stage requires a separate chat-LLM call per item (~3–5× Jev's cost) and heavy taxonomy UI; v1 relies on feed weights, Gate interests, and FeedBucket's existing rules/tags to keep operating cost under ~$1/month.
- **Destructive deduplication (D13):** Underlying `article` rows are NEVER deleted or merged destructively by the Gate or Story Dedupe.
- **Server / multi-user / cloud features (D1):** No FeedBucket server, no user accounts/quotas, no MCP server, no conversational agent chat, no custom chart views, no external forwarding (Raindrop/Readwise), no web-search claim-checking agent.
- **Smart adaptive per-feed polling intervals:** Orthogonal to AI triage; may be specced independently later.
- **New third-party Gradle dependencies (S36):** None permitted by default; all functionality builds on existing OkHttp, `kotlinx.serialization`, Room 2.7.2, WorkManager, DataStore, Jsoup, and Material 3 Expressive libraries.

---

## 1. Verified Source Facts (Evidence Base, `13305b8d`)

**Android baseline (`feedbucket-v0.2.0`):**
- **AI Summaries (shipped, schema v11):**
  - `infrastructure/aisummary/AiSummarySettingsStore.kt`: DataStore prefs `aiSummaryBaseUrl` (default `https://openrouter.ai/api/v1`) and `aiSummaryModel` (default `""`).
  - `infrastructure/aisummary/AiSummarySecretStore.kt`: `AndroidKeystoreAiSummarySecretStore` encrypts API key via `AES/GCM/NoPadding` in AndroidKeyStore (`ai_summary_api_key`) stored in private SharedPreferences (`ai_summary_secrets`); JVM-fakeable `AiSummarySecretStore` interface bound in `infrastructure/di/AiSummaryModule.kt`.
  - `infrastructure/aisummary/AiSummaryService.kt`: Platform-TLS `OkHttpClient` (certificate + hostname verification ON; 60 s read timeout), `normalizeEndpoint` enforcing HTTPS for public hosts and allowing plain HTTP only for loopback/RFC1918/`.local` hosts (`isLocalHost`), `htmlToPlainText` via Jsoup, `kotlinx.serialization` JSON builders/parsers, zero key leakage in errors/logs.
  - `ui/page/settings/aisummary/AiSummariesPage.kt` + `SettingsPage.kt` + `ui/page/nav3/AppEntry.kt` (`Route.AiSummaries` in `ui/page/nav3/key/NavKey.kt`).
- **Database (Room v11):**
  - `infrastructure/db/AndroidDatabase.kt`: `version = 11`, explicit migrations `MIGRATION_1_2` through `MIGRATION_10_11`, exported schemas `5.json`–`11.json`, external-content FTS4 `article_fts` synced by Room triggers, `article_summary` table added in v11.
  - `domain/model/feed/Feed.kt`: v8/v9 additive columns use `var` + `@ColumnInfo(defaultValue = ...)` due to Room 2.7.2 / KSP2 secondary-constructor setter resolution (`Feed.kt:43–46`).
  - `domain/model/article/Article.kt`: holds `rawDescription`, `shortDescription`, `fullContent` (locally extracted sanitized HTML, NULL when not extracted), `extractedAt`, `publishedAt`, `isUnread`, `isStarred`, `isUpdated`, `readAt`, `stateVersion`, and `*Lower` shadow columns.
- **Sync & Background Pipeline:**
  - `domain/service/SyncWorker.kt`: `enqueuePostSyncChain` chains `ReaderWorker` → `DownloadWorker.bulkRequest(...)` → `WidgetUpdateWorker` under unique work `POST_SYNC_WORK` (`ExistingWorkPolicy.KEEP`, exponential backoff 30 s).
  - `domain/service/ReaderWorker.kt`: `Semaphore(2)`, best-effort per-article extraction via `ExtractCoordinator`; per-article failures log and never return `Result.retry()` (E9c).
  - `domain/service/LocalRssService.kt`: runs `ActionRule.TYPE_STANDARD` at ingest (`storeEntries`) and recomputes `feed.medianBodyLength` per feed.
- **Query, Paging & Views:**
  - `domain/model/query/ScopeSql.kt`: single `@RawQuery` builder for `all`, `unread`, `updated`, `starred`, `recentlyRead`, combining `SearchSql` and query-time `MuteFilters` (mutes apply to `unread`/`updated` only, S15).
  - `domain/data/ArticlePagingListUseCase.kt` + `domain/model/article/ListGeneration.kt`: rolls an immutable `ListGeneration(rows: List<NeighborRow>, rolledAt: Long)` snapshot on scope entry, filter change, or explicit refresh (`rollGeneration()`). `GenerationPagingSource` pages by ID slices from `generation.ids`, keeping scroll position and Previous/Next navigation immune to read-state writes (S25a).
  - `domain/data/FilterStateUseCase.kt` + `domain/model/general/Filter.kt`: `FilterState(group, feed, filter, searchContent)` with `Filter.{Starred, Unread, All, Read}`.
- **UI & Preferences:**
  - `ui/page/home/flow/FlowPage.kt` + `ArticleItem.kt` (structural left gutter geometry, `FlowArticleList*` preferences in `ui/page/settings/color/flow/FlowPageStylePage.kt`).
  - `ui/page/home/feeds/detail/FeedDetailPage.kt` (full per-feed management surface).
  - `ui/page/home/reading/{ReadingPage,TopBar,BottomBar}.kt`.
  - `infrastructure/preference/Settings.kt` + `SettingsProvider.kt` (typed DataStore preferences + CompositionLocals).
- **Platform SQLite constraint:** `minSdk = 26` (Android 8.0 ships SQLite 3.18; SQLite math functions like `log2()` are NOT available until Android 14 / API 34+).

**Hotaru reference facts (`kogakure/hotaru` @ master):**
- Jev endpoint: `POST https://openrouter.ai/api/alpha/decisions` with `model: "~typesafe/jev-latest"`, `state: { ... }`, `questions: { ... }`. Returns `{ id, model, answers, usage: { input_tokens, output_tokens, cost } }`.
- Question primitives: `noul` → `{ noul: 0.0..1.0 }`; `score` → `{ score: 0.0..(levels-1) }` (continuous probability-weighted position); `choice` → `{ choice: "o1", probabilities: { o1: 0.8, ... } }`.
- Economics: Jev bills input tokens only (~$0.042/M), billing `state` once across all questions in a call (~$0.055/1k items for Gate + 3 scores; +~20% with 8 taste examples; +40–160 tokens per custom check; ~$0.056/1k candidate dedupe checks).
- Prompts & thresholds validated in Hotaru's `spikes/jev-bench`: Gate default threshold `0.35`, `<50` char empty rule, 2,400-char excerpt cap; Dedupe `same >= 0.50` AND `sufficient >= 0.80` on 1,200-char excerpts.

---

## 2. Final Data Shape (Room Schema v12 — Single Migration)

### T1 — One Consolidated Schema Migration Up Front (`MIGRATION_11_12`)
Mirroring `SPEC-v1` S1 ("Define FINAL model composition before features widen it"), **Wave T1** bumps `AndroidDatabase` from `version = 11` to `version = 12` via a single `MIGRATION_11_12`, commits `app/schemas/me.ash.reader.infrastructure.db.AndroidDatabase/12.json`, and verifies it with `Migration11To12Test`. Waves T2–T6 consume this schema with zero further migrations. Unused tables stay empty and zero-cost until their wave activates. Every foreign-key child column carries an explicit index (preventing Room KSP full-scan warnings, per `MIGRATION_9_10`).

#### 2.1 Additive columns on `feed` (`Feed.kt`)
Added as `var` properties with `@ColumnInfo(defaultValue = ...)` (per `Feed.kt:43–46` Room-KSP setter rule):
- `alwaysShow: Boolean = false` → `ALTER TABLE feed ADD COLUMN alwaysShow INTEGER NOT NULL DEFAULT 0`
- `weight: Double = 1.0` → `ALTER TABLE feed ADD COLUMN weight REAL NOT NULL DEFAULT 1.0` (valid range `[0.1, 2.0]`, default `1.0` neutral)

#### 2.2 New tables (9 tables)

| Table | Purpose | Columns, Keys & Indices |
| :--- | :--- | :--- |
| `ai_call_log` | Unified AI/Jev cost & token ledger (T1) | `id TEXT PRIMARY KEY NOT NULL` (OpenRouter generation ID or UUID), `stage TEXT NOT NULL` (`summary` \| `triage` \| `dedupe` \| `check_preview`), `articleId TEXT` (nullable, indexed), `kind TEXT NOT NULL` (`jev` \| `chat`), `model TEXT NOT NULL`, `tokensIn INTEGER NOT NULL DEFAULT 0`, `tokensOut INTEGER NOT NULL DEFAULT 0`, `costUsd REAL NOT NULL DEFAULT 0.0`, `createdAt INTEGER NOT NULL` (indexed). No FK on `articleId` so deleting/archiving old articles never erases monthly spend history. |
| `article_triage` | Per-article Gate & Signal/Facts/Hype state (T2) | `articleId TEXT PRIMARY KEY NOT NULL` FK → `article(id) ON DELETE CASCADE` (indexed), `status TEXT NOT NULL DEFAULT 'pending'` (`pending` \| `done` \| `skipped` \| `failed`; indexed), `gateReason TEXT` (`worth` \| `empty` \| `always_show` \| `budget` \| `muted` \| `disabled`), `worth REAL`, `signal REAL`, `facts REAL`, `hype REAL`, `model TEXT`, `engine TEXT` (`jev` \| `fallback`), `triagedAt INTEGER`, `retryCount INTEGER NOT NULL DEFAULT 0`, `nextRetryAt INTEGER`, `errorMessage TEXT`. |
| `article_feedback` | User votes & score agreement labels (T4) | `articleId TEXT PRIMARY KEY NOT NULL` FK → `article(id) ON DELETE CASCADE` (indexed), `vote INTEGER NOT NULL DEFAULT 0` (`-1` \| `0` \| `1`), `voteReason TEXT` (`topic` \| `source` \| `clickbait` \| null), `votedAt INTEGER` (indexed), `labels TEXT NOT NULL DEFAULT ''` (sorted CSV subset of `facts,hype,signal`), `labeledAt INTEGER` (indexed). |
| `taste_review` | Daily taste review snapshots (T4) | `id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL`, `sinceAt INTEGER NOT NULL`, `untilAt INTEGER NOT NULL` (indexed), `voteCount INTEGER NOT NULL DEFAULT 0`, `labelCount INTEGER NOT NULL DEFAULT 0`, `agreementRate REAL`, `summary TEXT NOT NULL`, `createdAt INTEGER NOT NULL`. |
| `taste_change` | Undoable/proposable weight change log (T4) | `id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL`, `reviewId INTEGER NOT NULL` FK → `taste_review(id) ON DELETE CASCADE` (indexed), `targetKind TEXT NOT NULL` (`feed` \| `keyword`), `targetId TEXT NOT NULL` (indexed), `targetName TEXT NOT NULL`, `fromWeight REAL NOT NULL`, `toWeight REAL NOT NULL`, `netVotes INTEGER NOT NULL`, `status TEXT NOT NULL` (`applied` \| `proposed` \| `undone` \| `dismissed`; indexed), `createdAt INTEGER NOT NULL`. |
| `user_check` | User-defined check definitions, max 10 (T5) | `id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL`, `name TEXT NOT NULL`, `iconKey TEXT NOT NULL`, `kind TEXT NOT NULL` (`yesno` \| `scale` \| `choice`), `question TEXT NOT NULL`, `lowLabel TEXT`, `highLabel TEXT`, `levels INTEGER`, `optionsJson TEXT`, `colorScheme TEXT NOT NULL DEFAULT 'high_good'` (`sides` \| `high_good` \| `low_good`), `enabled INTEGER NOT NULL DEFAULT 1`, `position INTEGER NOT NULL DEFAULT 0`, `fingerprint TEXT NOT NULL`, `createdAt INTEGER NOT NULL`. |
| `article_check_answer` | Per-article answers to user checks (T5) | `articleId TEXT NOT NULL` FK → `article(id) ON DELETE CASCADE`, `checkId INTEGER NOT NULL` FK → `user_check(id) ON DELETE CASCADE`, `applies REAL` (null for `yesno`), `value REAL NOT NULL` (`0..1`), `choiceIndex INTEGER` (null unless `choice`), `questionFingerprint TEXT NOT NULL`, `model TEXT NOT NULL`, `checkedAt INTEGER NOT NULL`. `PRIMARY KEY(articleId, checkId)`; indices on `articleId` and `checkId`. |
| `story` | Clustered multi-source news stories (T6) | `id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL`, `title TEXT NOT NULL`, `createdAt INTEGER NOT NULL`, `updatedAt INTEGER NOT NULL` (indexed). |
| `article_story` | Non-destructive article-to-story membership (T6) | `articleId TEXT PRIMARY KEY NOT NULL` FK → `article(id) ON DELETE CASCADE`, `storyId INTEGER NOT NULL` FK → `story(id) ON DELETE CASCADE` (indexed), `matchKind TEXT NOT NULL` (`url` \| `jev` \| `fallback`), `sameConfidence REAL`, `joinedAt INTEGER NOT NULL`, `userSplit INTEGER NOT NULL DEFAULT 0`. |

**Invariants on `article`:** Zero columns added to `article`. `article_triage`, `article_feedback`, `article_check_answer`, and `article_story` are derived/user-overlay tables cascading on article delete; writing them NEVER modifies `article.rawDescription`, `article.fullContent`, `article.originalContent`, `article.isUpdated`, or `article.stateVersion` (preserving Wave E/F/G and S18a/S25a invariants).

---

## 3. Shared AI Transport, Jev Client & Cost Budget (Wave T1)

### T2 — Primary Jev Path + Automatic Chat-LLM Fallback
- **Primary path (OpenRouter):** When `AiTriageSettings.useJevWhenOpenRouter == true` AND the configured `AiSummarySettings.baseUrl` resolves to OpenRouter (`openrouter.ai` host, default `https://openrouter.ai/api/v1`), triage and dedupe calls invoke `OpenRouterDecisionsClient.decide()` against `POST <origin>/api/alpha/decisions` with `model = "~typesafe/jev-latest"`.
- **Automatic fallback path:** Whenever (a) the user's configured base URL is NOT OpenRouter (e.g., OpenAI, LAN Ollama, or any OpenAI-compatible server), (b) `useJevWhenOpenRouter == false`, or (c) Jev fails with a non-budget, non-auth, non-cancellation error (HTTP 5xx, 404, timeout, missing required answer field), the caller falls back automatically to structured-JSON `/chat/completions` using `triageFallbackModel.ifBlank { aiSummarySettings.model }`.
- **Auth/budget failures never fall back silently:** HTTP `401`/`402`, `BudgetExceededError`, or `CancellationException` stop immediately without burning a second request.
- **No separate API key required:** Reuses the existing `AiSummarySecretStore` (AndroidKeyStore AES-GCM) and `AiSummarySettingsStore.baseUrl`. Users who already configured OpenRouter for AI Summaries need only enable AI Triage and confirm their budget.

### T3 — Transport Safety, URL Derivation & Secret Hygiene
- Derives HTTP transport from the app's **platform-TLS** `OkHttpClient` (same as `AiSummaryService`; certificate + hostname verification ON, never `trustAllCerts`), with explicit timeouts (`connect = 15 s`, `read = 45 s`, `call = 60 s`).
- OpenRouter Decisions URL derivation: extract `scheme://host[:port]` from `AiSummarySettings.baseUrl` and append `/api/alpha/decisions` (with explicit HTTPS enforcement; plain `http://` allowed ONLY for `AiSummaryService.isLocalHost` test/LAN fixtures).
- Sends `HTTP-Referer: https://github.com/jcrabapple/feedbucket-android` and `X-Title: FeedBucket` headers on OpenRouter calls.
- **Secret hygiene:** API key is never logged, never stored in DataStore/Room, and never included in `errorMessage` or exception strings.

### T4 — Cost Ledger & Hard Monthly Budget (`AiBudgetGuard`)
- Every paid background call (`triage`, `dedupe`, `check_preview`) MUST pass through `AiBudgetGuard.execute { ... }`:
  1. **Pre-flight check:** Query `ai_call_log` sum of `costUsd` for the current calendar month (in device local timezone, `1st 00:00:00` to now). If `monthlyBudgetUsd <= 0.0` OR `spentUsd >= monthlyBudgetUsd`, abort BEFORE any network request with `AiBudgetExceededException`.
  2. **Execute & record:** On HTTP 200 success, insert one row into `ai_call_log` using OpenRouter's `id` (`OnConflictStrategy.IGNORE`, preventing double-recording on replay), `tokensIn`, `tokensOut`, and `usage.cost` (falling back to `0.0` with a Timber warning when non-OpenRouter endpoints omit `usage.cost`).
  3. **In-flight tolerance:** Under `Semaphore(3)` concurrency, up to 3 in-flight calls may complete near the cap; no new call starts once the cap is reached.
- **Manual AI Summaries (`stage = "summary"`):** `AiSummaryService` records completed calls into `ai_call_log` so **Settings → AI Costs** gives a complete picture of total AI spend. Manual on-demand summary taps are **not** hard-blocked by the background budget cap unless the user toggles "Also enforce budget on manual summaries" (default OFF).
- **Cost Overview UI (`Settings → AI → Costs & Budget`):** Displays Today spend, This Month spend vs. budget bar, 7-day rolling monthly forecast, breakdown by stage (`Triage`, `Dedupe`, `Summaries`, `Check previews`) with 30-day average cost per item, breakdown by model, and budget input (`$0`–`$100`, default `$2.00` when triage is enabled).

### T5 — Settings & Preferences (`AiTriageSettingsStore`)
Stored in DataStore (non-secret only; API key stays exclusively in `AiSummarySecretStore`):

| Preference | Default | Notes |
| :--- | :--- | :--- |
| `triageEnabled` | `false` | Master opt-in switch; OFF = zero background AI calls, zero triage UI clutter |
| `triageEnabledSince` | `0L` (set to `now` on first enable) | Prevents billing historical backlog when first enabled |
| `monthlyBudgetUsd` | `2.0` | Hard monthly cap for background AI stages (`0.0` pauses all paid stages) |
| `useJevWhenOpenRouter` | `true` | Uses `~typesafe/jev-latest` on `/api/alpha/decisions` when base URL is OpenRouter |
| `triageFallbackModel` | `""` | Falls back to `AiSummarySettings.model` when blank |
| `triageWifiOnly` | `true` | `NetworkType.UNMETERED` constraint on `TriageWorker` |
| `triageChargingOnly` | `false` | Optional `requiresCharging` constraint on `TriageWorker` |
| `gateEnabled` | `true` (active only when `triageEnabled`) | When OFF, items are still scored for Signal/Facts/Hype but never gated out |
| `gateThreshold` | `0.35` (`35%`) | Range `0.05..0.95`; applies instantaneously to all scored items |
| `gateInterests` | `""` (multiline, ≤50 lines, auto-sorted on save) | When blank, falls back dynamically to user's feed group names + `feed.tags` |
| `rankingFactors` | `source=1, signal=1, facts=1, hype=1, story=1, halfLifeHours=24` | Factors `0.0..3.0` step `0.25`; half-life ∈ `{6, 12, 24, 48, 96, 168}` |
| `dedupeEnabled` | `false` | Opt-in in Wave T6 (requires `triageEnabled`) |
| `storyMarkSiblingsRead` | `true` | Marking a collapsed story lead read marks sibling story articles read |
| `flowArticleListScores` | `OFF` | **Binding (user decision #4):** list-row score bars & check icons stay hidden until explicitly opted in |

### T6 — Settings Navigation Structure
`SettingsPage` keeps one clean **AI** entry (renamed from "AI Summaries" to **"AI & Signal"** or keeping **"AI Summaries"** + adding **"Signal & Triage"** hub—implementation uses a unified **AI Hub** screen reachable from `Route.AiSettings` while preserving backward-compatible navigation from `AiSummaryOverlay`'s "Configure AI" CTA):
- Endpoint & API Key (shared with AI Summaries, plus Jev connection probe)
- Gate & Interests (T2)
- Ranking ("For You" factors & half-life) (T3)
- Taste & Feedback (proposals, undo log, agreement trend) (T4)
- Custom Checks (T5)
- Story Dedupe (T6)
- Costs & Monthly Budget (T1)

---

## 4. The Gate, Signal / Facts / Hype Scoring & `TriageWorker` (Wave T2)

### T7 — Combined Triage Prompt & Parsing (`TriagePrompts.kt`, `TriageParser.kt`)
One Jev call asks four fixed questions simultaneously (plus enabled Wave T5 checks):
- **Input text:** Plain text of `article.fullContent ?: article.rawDescription` stripped via `UpdateDetection.plainText(...)` (single canonical stripper, E5), truncated to **`2,400` characters** (`GATE_TEXT_CHARS = 2400`).
- **Jev `state` object:**
  ```json
  {
    "title": "<article.title>",
    "source": "<feed.name>",
    "published_at": "<ISO-8601 publishedAt or date>",
    "excerpt": "<first 2400 plain-text chars>",
    "reader_interests": ["<interest1>", "..."],
    "section_keywords": { "hype": [], "facts": [], "signal": [] },
    "taste_examples": [ { "title": "...", "source": "...", "verdict": "liked|disliked", "why": "..." } ]
  }
  ```
- **Jev `questions` map (verbatim Hotaru `spikes/jev-bench/commands/hotaru/triage` criteria):**
  - `worth` (`type: "noul"`): *"Is the item in `title` and `excerpt` worth the attention of a reader whose interests are listed in `reader_interests`? `taste_examples` lists items the reader liked or disliked."* (`true` = substance: article/essay/tutorial/review/analysis/news/creative work about an interest; `false` = filler: empty/teaser, bare link, ad/sponsor read, meme/clip with nothing in it, clickbait, rumor, off topic).
  - `hype` (`type: "score"`, 4 levels `0..3`): `["No hype", "Some promotional tone", "Mostly hype", "Pure hype"]`.
  - `facts` (`type: "score"`, 4 levels `0..3`): `["No source for its claims", "Reported secondhand", "Primary source or specific, checkable details", "Primary source with code, numbers or a release"]`.
  - `signal` (`type: "score"`, 4 levels `0..3`): `["Not actionable", "Background only", "Useful soon", "Act on it now"]`.
- **Normalization:**
  - Jev: `worth = clamp01(answers.worth.noul)` (missing `worth` throws → triggers fallback); each score `clamp01(answers[name].score / 3.0)` rounded to 3 decimal places (`null` if omitted).
  - Chat fallback: strict `response_format` (`json_schema` with `strict: true`, falling back to prompt-enforced JSON extraction for servers like Ollama that ignore `json_schema`); `worth` boolean → `1.0` / `0.0`; integer levels `0..3` → `level / 3.0` (`0.0`, `0.333`, `0.667`, `1.0`).
- **Reader interests resolution:** Non-blank lines from `gateInterests` (max 50, trimmed, deduplicated); if empty, fall back automatically to distinct non-blank names of the account's `group` rows and `feed.tags` tokens (sorted alphabetically).

### T8 — Gate Decision Rules & Live Re-Thresholding (`GatePolicy.kt`)
1. **Free `< 50` char rule (`MIN_GATE_TEXT_CHARS = 50`):** If `plainText.length < 50`:
   - If `feed.alwaysShow`: store `status = "done"`, `gateReason = "always_show"`, scores `null` (no API call).
   - Else: store `status = "done"`, `gateReason = "empty"`, scores `null` (no API call; item is filtered out).
2. **`feed.alwaysShow` with ≥ 50 chars:** Still calls Jev/fallback for `signal`/`facts`/`hype` (and checks), stores `gateReason = "always_show"` and `worth` (for diagnostics), and NEVER filters the article out.
3. **Standard article with ≥ 50 chars:** Calls Jev/fallback, stores `status = "done"`, `gateReason = "worth"`, `worth`, `signal`, `facts`, `hype`, `model`, `engine`, `triagedAt`.
4. **Live filtering predicate (binding — zero re-calls on threshold change):**
   An article is **gated out** at query time iff ALL of:
   - `triageEnabled && gateEnabled`
   - `feed.alwaysShow == false`
   - `article_triage.status == 'done'`
   - `article_triage.gateReason == 'empty' OR (article_triage.gateReason == 'worth' AND article_triage.worth < :currentThreshold)`
   - Untriaged (`NULL` / `pending` / `skipped` / `failed`) items are **never hidden** — new arrivals appear immediately and failed calls fail open.
   - Moving the threshold slider (5%–95%) or toggling `feed.alwaysShow` rolls a fresh `ListGeneration` and takes effect **instantly with zero API calls**.

### T9 — `TriageWorker` & Post-Sync Chain Integration
- **WorkManager chain (`SyncWorker.kt`):**
  `ReaderWorker` → **`TriageWorker`** (chained when `triageEnabled == true`; no-op instant `Result.success()` when OFF) → `DownloadWorker.bulkRequest(...)` → `WidgetUpdateWorker`.
  - Ordering rationale: (a) `ReaderWorker` runs first so `isFullContent` feeds already have `article.fullContent` populated before triage; (b) `TriageWorker` runs before `DownloadWorker` so bulk offline downloads skip gated-out articles!
- **Constraints:** `NetworkType.UNMETERED` when `triageWifiOnly == true` else `NetworkType.CONNECTED`; `requiresCharging = triageChargingOnly`.
- **Selection & batching:**
  - Candidate query: articles where `isUnread = 1`, `date >= triageEnabledSince`, NOT excluded by active `MuteFilters` (muted noise never burns tokens!), and either no `article_triage` row exists OR (`status = 'failed'` AND `retryCount < 3` AND `nextRetryAt <= now`). Ordered `date ASC, rowid ASC` (oldest first, required for Wave T6 story ordering).
  - Cap per run: **`BATCH_CAP = 25`** items, concurrency **`Semaphore(3)`** for Gate stage (Wave T6 dedupe runs sequentially on passed items inside the same batch). If more eligible items remain and budget allows, enqueue one follow-up unique `TriageWorker` work item (`ExistingWorkPolicy.KEEP`).
- **Idempotency & retry backoff:**
  - Each item's `article_triage` write (+ Wave T5 `article_check_answer` writes) and `ai_call_log` insert run inside one Room transaction — killing the process mid-batch never double-processes already-committed items.
  - On per-article error (network/parse): increment `retryCount` and set `nextRetryAt = now + backoff(retryCount)` where backoff = **2 min** (retry 1), **5 min** (retry 2), **15 min** (retry 3). After 3 retries, row stays `failed` until manually re-scored.
  - On `AiBudgetExceededException`: mark remaining batch items `skipped` (`gateReason = "budget"`) and return `Result.success()`.
  - Best-effort isolation (mirrors `ReaderWorker` E9c): per-article failures NEVER return `Result.retry()` for the whole worker; only structural DB/scope failures retry.

### T10 — `ScopeSql` View Matrix & Non-Destructive Filtered View
Extending `SPEC-v1` S15 view matrix:

| View | Mute Rules (S15) | Gate Filter (T8) | Story Collapse (T25) |
| :--- | :---: | :---: | :---: |
| `unread` | Applied | Applied (when active) | Applied (when active) |
| `all` | Ignored | Applied (when active) | Applied (when active) |
| `updated` | Applied | Ignored | Ignored |
| `starred` | Ignored | **Never** (starred always visible) | Ignored |
| `recentlyRead` | Ignored | **Never** | Ignored |
| `filtered` *(new)* | Ignored | **Inverse** (shows ONLY gated-out items, newest first) | Ignored |
| `search` (any query) | Per underlying view | **Never** (filtered hits show a subtle "Filtered" badge) | Ignored |

- **UI access to Filtered view:** In `FlowPage`, when `triageEnabled && gateEnabled` and the current scope has `filteredCount > 0`, show a quiet secondary pill in the stream header/subheader (e.g. `"4 filtered"`). Tapping opens the Filtered view (or sheet/route) listing gated-out items newest first, each with its human reason (`"Worth 21% · below 35% threshold"` or `"Too little text (< 50 chars)"`), its Signal/Facts/Hype scores (when present), and two quick actions: **"Always show feed"** and **"Re-score"**.
- **Mark-all-as-read:** Respects active Gate filter (marking Unread as read never silently sweeps Filtered items, and vice versa).

### T11 — List-Row Score Visibility Contract (Binding — User Decision #4)
- **Default OFF on article lists:** Signal/Facts/Hype micro-bars and Wave T5 check icons are **hidden on `ArticleItem` rows by default**, preserving FeedBucket's quiet, low-density M3 Expressive list aesthetic (D4).
- **Opt-in toggle:** New `FlowArticleListScoresPreference` (`ON` / `OFF`, default `OFF`) exposed in **Settings → Color & Style → Article List** (`FlowPageStylePage.kt`) AND mirrored in **Settings → AI → Signal & Triage**.
- **Always visible in non-list surfaces (when triage data exists):**
  - **Reader (`ReadingPage`):** Subtle collapsible/inline metadata strip below the article header showing Signal / Facts / Hype bars, enabled check badges, and a tap target for the *Why?* / feedback sheet.
  - **Filtered view:** Always shows scores + filter reason so the user can audit false negatives.
- **Visual & accessibility grammar (when shown):**
  - 3 compact horizontal bars with icons (`Bolt` Signal, `Verified` Facts, `Campaign` Hype) using M3 semantic color roles only (`primary` for Signal, `onSurfaceVariant` for Facts, `tertiary`/`error` muted tone for Hype — zero hardcoded hex, S37).
  - TalkBack `contentDescription`: `"Signal 72, Facts 40, Hype 10"` (merged into one concise semantic node).

### T12 — Manual Re-Score & Per-Feed `Always Show`
- **`FeedDetailPage.kt`:** Add an **"Always show (bypass AI gate)"** switch (`RYSwitch`, visible when `triageEnabled == true`). Toggling updates `feed.alwaysShow` in Room and immediately rolls `ArticlePagingListUseCase` so previously filtered items from that feed reappear at once.
- **Manual re-score:** Overflow/reader action **"Re-score article"** resets that article's `article_triage` retry counter, runs a single foreground triage call (with full `AiBudgetGuard` check, honoring current interests, taste examples, and checks), updates Room in place, and shows a brief snackbar/inline confirmation on completion or failure.

---

## 5. "For You" Ranking, Score Sorting/Bounds & Explainable "Why?" (Wave T3)

### T13 — Single-Source Kotlin `RankCalculator` (`domain/model/ranking/RankCalculator.kt`)
One pure-Kotlin calculator powers BOTH stream ordering and the *"Why?"* breakdown (eliminating SQL/Kotlin drift and avoiding SQLite `log2()` incompatibility on Android API 26–33):

- **Point components (exact Hotaru scale — `+1.0 pt` = 1 freshness half-life):**
  - `source = log2(feed.weight.coerceIn(0.1, 2.0))` → Much less (`0.25`) = `−2.0`, Less (`0.5`) = `−1.0`, Neutral (`1.0`) = `0.0`, More (`1.5`) = `+0.585`, Much more (`2.0`) = `+1.0`.
  - `signal = if (signal == null) 0.0 else (signal - 0.5) * 2.0` (`−1.0..+1.0`; null = neutral `0.0`).
  - `facts = if (facts == null) 0.0 else (facts - 0.5) * 2.0` (`−1.0..+1.0`; null = neutral `0.0`).
  - `hype = if (hype == null) 0.0 else (0.5 - hype) * 2.0` (inverted: Hype `0` = `+1.0`, Hype `1.0` = `−1.0`; null = `0.0`).
  - `story = min(2.0, log2(max(1, storySize).toDouble()))` (`0.0` for standalone, `+1.0` for 2 sources, `+2.0` for ≥4 sources; `0.0` before Wave T6).
  - `keywords = 0.0` *(reserved extension slot for deferred AI Keywords, T26)*.
  - `quality = f.source * source + f.signal * signal + f.facts * facts + f.hype * hype + f.story * story + f.keywords * keywords`.
  - `freshness(now) = -(nowMs - publishedMs).toDouble() / (halfLifeHours * 3_600_000.0)` (uses `publishedAt ?: date`; not clamped, matching Hotaru).
  - `total(now) = quality + freshness(now)`.
- **Epoch-stable sort key (`rankSortKey`):**
  `round((quality + (publishedMs - RANK_EPOCH_MS).toDouble() / (halfLifeHours * 3_600_000.0)) * 1000.0).toLong()` where `RANK_EPOCH_MS = 2026-01-01T00:00:00Z`.
  Because `now` is constant across all items in a snapshot, sorting descending by `rankSortKey` (tie-broken by `date DESC, rowid DESC`) is mathematically identical to sorting by `total(now)` while staying invariant across paging/navigation.

### T14 — `ListGeneration` & `FilterState` Integration
- Extend `FilterState` (`FilterStateUseCase.kt`) with:
  - `sortOrder: StreamSortOrder = StreamSortOrder.DEFAULT` (`DEFAULT` respects existing `SortUnreadArticlesPreference` Newest/Oldest; `FOR_YOU`, `SIGNAL`, `FACTS`, `LEAST_HYPE`, plus Wave T5 `CHECK_HIGH` / `CHECK_LOW`).
  - `scoreBounds: ScoreBounds = ScoreBounds.NONE` (`minSignal: Double?`, `minFacts: Double?`, `maxHype: Double?`, plus Wave T5 `checkFilter: CheckFilter?`).
- **Behavior in `ArticlePagingListUseCase.kt`:**
  - When `sortOrder == DEFAULT` and `scoreBounds == NONE` and no active story collapse: takes the exact existing `ScopeSql.rows(...)` path (zero regression, zero overhead).
  - When `FOR_YOU`, a score sort, or score bounds are active:
    1. Query the scope's lightweight projection `(articleId, feedId, date, publishedAt, rowId, feedWeight, signal, facts, hype, storyId)` in one SQLite query (applying `ScopeSql` scope/view/mute/gate predicates).
    2. Apply `scoreBounds`: any active bound excludes unscored (`null`) items.
    3. Sort in Kotlin:
       - `FOR_YOU`: `rankSortKey DESC, date DESC, rowId DESC` (unscored items get `0.0` quality — never buried).
       - `SIGNAL` / `FACTS`: score `DESC`, nulls LAST, tie-break `date DESC, rowId DESC`.
       - `LEAST_HYPE`: hype `ASC`, nulls LAST, tie-break `date DESC, rowId DESC`.
    4. Construct the immutable `ListGeneration` (`NeighborRow` with `sortKey = computedSortKey`).
  - **S25a preserved:** Read-state toggles never reorder or evict rows mid-session; Previous/Next navigation walks the ranked `ListGeneration` seamlessly.
  - **Date sticky headers:** Automatically suppressed when `sortOrder` is non-chronological (`FOR_YOU`, `SIGNAL`, `FACTS`, `LEAST_HYPE`) because articles are not grouped by calendar day.

### T15 — Sort Sheet, Feed Weights & Ranking Settings UI
- **`FlowPage` Sort & Bounds Sheet:** Compact sort/filter chip or TopBar action (visible when `triageEnabled == true`, ≥48 dp target) opening an M3 `ModalBottomSheet`:
  - Sort chips: `Newest` (default), `For you`, `Most Signal`, `Most Facts`, `Least Hype`.
  - Score bound chips: Signal (`Any / 25+ / 50+ / 75+`), Facts (`Any / 25+ / 50+ / 75+`), Hype (`Any / ≤75 / ≤50 / ≤25`).
  - Active bounds update unread count & Mark-all-as-read scope to match visible items.
- **`FeedDetailPage` Weight Control:** 5-step selector (*Much less `0.25`*, *Less `0.5`*, *Neutral `1.0`*, *More `1.5`*, *Much more `2.0`*). If a Taste Review nudged the weight to an intermediate value (e.g. `0.9`), display the exact numeric weight alongside the nearest step without snapping until the user changes it.
- **`Settings → AI → Ranking`:** Sliders (`0×` Off to `3×`, step `0.25`) for Source, Signal, Facts, Hype, and Story Coverage; Freshness half-life chips (`6h`, `12h`, `1d`, `2d`, `4d`, `1w`); **Reset to defaults** button.

### T16 — Explainable "Why?" Breakdown Sheet
- Computes `RankCalculator.breakdown(article, feed, triage, storySize, rankingSettings, now)` on demand.
- Shows each factor's raw input (e.g., `"Source · More (1.5×)"`, `"Signal · 78"`, `"Hype · 12"`, `"Freshness · 14h old"`), its weighted point contribution (`+0.58`, `+0.56`, `+0.76`, `−0.58`), and the total rank (`+1.32`), plus a button to open **Settings → AI → Ranking**.
- Reachable from: (a) Reader's triage strip (always available when triage is active), and (b) a tappable `"Why? +1.3"` chip on `ArticleItem` when `sortOrder == FOR_YOU` AND `FlowArticleListScoresPreference == ON`.

---

## 6. Closed-Loop Taste Feedback & Undoable Reviews (Wave T4)

### T17 — User Feedback Actions (`article_feedback`)
- **Votes:** **More of this** (`vote = +1`) or **Less of this** (`vote = -1`). Tapping **Less of this** offers an optional single-tap reason chip row: *Not my topic* (`topic`), *Bad source* (`source`), *Clickbait* (`clickbait`), or leave blank. Tapping an active vote again clears it (`vote = 0`).
- **Score Labels (optional agreement audit):** User can tap *Signal*, *Facts*, or *Hype* pills in the Reader triage/breakdown sheet to record their own ground-truth label (`labels` CSV, `labeledAt`).
- **Placement (calm UI):** Placed inside the Reader triage strip / overflow menu and `ArticleItem` long-press menu — never cluttering every article card with extra thumb buttons.

### T18 — Live Jev `taste_examples` Builder (`TasteService.kt`)
- Queries `article_feedback` joined with `article` and `feed` over the last **90 days** (`TASTE_EXAMPLE_DAYS = 90`), newest feedback first (limit 200).
- Classification:
  - **Liked:** `vote == 1` OR (`vote == 0` AND `"signal" in labels`).
  - **Disliked:** `vote == -1` OR (`vote == 0` AND `"hype" in labels`).
- Selection: Up to **4 liked** and **4 disliked**, **at most 1 item per `feedId` on each side** (so one prolific feed cannot dominate taste), interleaved `liked[0], disliked[0], liked[1], disliked[1], ...` (max 8 examples).
- Each example carries `{ title, source, verdict, why? }` where `why` joins user labels and downvote reason (e.g., `"Hype, clickbait"`).
- Injected into `TriagePrompts` for both Jev (`state.taste_examples`) and the chat fallback system prompt.

### T19 — Deterministic Daily Taste Reviews (`TasteReviewService.kt`)
- **Zero AI calls, single Room `@Transaction`:** Runs at most once per 24 hours via a lightweight periodic WorkManager task (only when `triageEnabled == true`) or immediately on **"Review now"** in **Settings → AI → Taste**. If zero new votes and zero new labels occurred since the previous review's `untilAt` (first review looks back 30 days), nothing is stored.
- **Vote-to-signal mapping (Hotaru parity):**
  - `More of this (+1)` → feed `+1` *(future keyword `+1`)*
  - `Less of this (-1, no reason)` → feed `-1` *(future keyword `-1`)*
  - `Less of this: Bad source` → feed `-2` *(future keyword `0`)*
  - `Less of this: Clickbait` → feed `-1` *(future keyword `0`)*
  - `Less of this: Not my topic` → feed `0` *(logged for `taste_examples` + future keyword `-1`)*
- **Small automatic nudges vs. explicit proposals:**
  - For each subscribed feed with `|net| >= 2`: auto-apply a nudge of `±0.1` clamped to `[0.1, 2.0]`, logged as `status = "applied"`.
  - For each subscribed feed with `|net| >= 4`: ALSO create a `status = "proposed"` change toward the next discrete step in `[0.25, 0.5, 1.0, 1.5, 2.0]` (never applied silently).
- **Reversible actions (mirrors Wave D `StateApplyRun` ledger):**
  - **Undo** on an `applied` change: restores `feed.weight` to `fromWeight`, marks row `undone`.
  - **Apply** on a `proposed` change: captures current `feed.weight` as `fromWeight` (preserving any manual edits made meanwhile), writes `toWeight`, marks `applied` (now undoable!).
  - **Dismiss** on a `proposed` change: marks `dismissed`.
- **Agreement tracking:** Compares user labels against AI scores (`signal >= 0.5` agrees with `signal`, `facts >= 0.5` with `facts`, `hype >= 0.5` with `hype`), reporting overall agreement % and weekly buckets for the last 8 weeks in **Settings → AI → Taste**.

---

## 7. Custom User Checks (Wave T5)

### T20 — Check Definitions & Starter Templates (`user_check`)
- Maximum **10 checks** per installation. Each check has:
  - `name` (≤32 chars), `iconKey` (curated set of Material Icons), `question` (≤200 chars), `kind ∈ {yesno, scale, choice}`:
    - `yesno`: `lowLabel` (default `"No"`), `highLabel` (default `"Yes"`).
    - `scale`: `lowLabel`, `highLabel`, `levels ∈ 2..10` (default `5`).
    - `choice`: `optionsJson` (2–8 option labels).
  - `colorScheme ∈ {sides, high_good, low_good}` (e.g., Politics uses `sides` neutral/sky/amber rather than red/green).
  - `enabled` toggle and display `position`.
- **4 starter templates** in **Settings → AI → Checks**: *Sponsored* (`yesno`, low_good), *Depth* (`scale` 1–5, high_good), *AI Stance* (`scale` Skeptical↔Enthusiastic, sides), *Politics* (`scale` Left↔Right, sides).

### T21 — Piggyback Execution, `_applies` Gating & Fingerprinting
- Enabled checks are appended by position (`check_1`, `check_1_applies`, …; choice options `o1`, `o2`, …) to the **exact same Jev call** in `TriagePrompts` (and the chat fallback `json_schema`).
- **`_applies` gate:** For `scale` and `choice` checks, Jev is also asked `check_k_applies` (`noul`). If `applies < 0.5` (`CHECK_APPLIES_THRESHOLD = 0.5`), the UI hides the badge and check bounds exclude the article (preventing e.g. a camera lens review from showing a fake neutral Politics icon). `yesno` checks always apply (`applies = null`).
- **Question fingerprinting:** `fingerprint = sha256(kind | question | lowLabel | highLabel | levels | optionsJson)`.
  - Editing cosmetic fields (`name`, `iconKey`, `colorScheme`, `enabled`, `position`) keeps existing `article_check_answer` rows.
  - Editing semantic fields changes `fingerprint`, deletes stale answers for that check, and causes in-flight replays with an old fingerprint to be ignored.

### T22 — Live 10-Article Preview, Filtering & UI
- **"Try on 10 recent articles"** in Check Editor: runs the unsaved draft check against the 10 newest passed articles (through `AiBudgetGuard`, `stage = "check_preview"`, capped at 50 previews / 24 h), displays each article's title + answer + cost, and writes nothing to `article_check_answer`.
- **FlowPage filtering/sorting:** Enabled checks appear in the Sort & Bounds sheet (`yesno` yes/no filter + sort; `scale` outer-35% low/high filter + sort; `choice` per-option filter).
- **Display:** Always shown in the Reader triage strip (with tap-to-inspect label & percentage, e.g. `"Sponsored: No · 4%"`); on `ArticleItem` rows ONLY when `FlowArticleListScoresPreference == ON` (respecting **T11**).

---

## 8. Non-Destructive Story Dedupe (Wave T6)

### T23 — Non-Destructive Guarantee (D13)
Story Dedupe NEVER deletes, hides permanently, or overwrites any `article` row. Grouping lives solely in `story` and `article_story`. Every article remains individually searchable, starrable, downloadable, and one tap away from being split back into a standalone card (`userSplit = 1`).

### T24 — 3-Tier Dedupe Funnel (`StoryDedupeService.kt`)
Runs inside `TriageWorker` when `triageEnabled && dedupeEnabled`, **sequentially oldest-first** on articles that passed the Gate (or are `always_show`) and are not already in `article_story`:
1. **Canonical URL match (free):** Normalize link (strip UTM/tracking query params, fragment, trailing slash, lowercase host). If another feed's article shares the canonical URL, join its story (`matchKind = "url"`, zero API calls).
2. **Local `article_fts` title shortlist (free):** Tokenize `article.title`, remove English stop words, keep tokens ≥ 3 chars. Query `article_fts` for articles from **other feeds** published within **±3 days** whose title shares either ≥ 2 meaningful words OR ≥ 1 word of length ≥ 6 (proper nouns/entities). Deduplicate candidates by `storyId` (or standalone `articleId`) and keep the **top 3** most overlapping candidates. If 0 candidates → done (zero API calls).
3. **Jev confirmation (fallback to chat):** For each candidate (best first, stopping on first match), make one `decide()` call passing the new item + up to 3 items of the candidate story (title + first `1,200` chars plain text each) and asking:
   - `same` (`noul`): do these report the same underlying event/announcement/release?
   - `sufficient` (`noul`): is there enough text on both sides to tell reliably (not bare teasers)?
   - Merge iff **`same >= 0.50` AND `sufficient >= 0.80`** (matching Hotaru's zero-false-merge threshold; chat fallback requires both booleans `true`).
   - On match: create `story` row if candidate was standalone (inserting candidate first), then insert new item into `article_story` (`matchKind = "jev"|"fallback"`, `sameConfidence = same`).

### T25 — Stream Collapse, Story Coverage Sheet & Read Propagation
- **Grouping in `ArticlePagingListUseCase`:** When `dedupeEnabled` is active on `unread` or `all` views, rows sharing a `storyId` (with `userSplit == 0`) collapse onto the **earliest visible article** in the scope. That lead row carries `storySize` (count of visible distinct feeds in the story) and `alsoCoveredBy` IDs.
- **Ranking boost:** `RankCalculator` adds `min(2.0, log2(storySize))` × `rankingFactors.story` in *For You* mode.
- **UI (`ArticleItem` & Reader):** Lead cards with `storySize > 1` display a compact `"+N sources"` chip (shown whenever `dedupeEnabled == true`, independent of `FlowArticleListScoresPreference`, because collapsing hides sibling cards and must stay discoverable). Tapping opens the **Story Coverage** bottom sheet listing every source chronologically (oldest first) with links to open any version and a **"Split from story"** button (sets `userSplit = 1`, immediately restoring that article as its own card; **"Put back in story"** reverses it).
- **Read propagation:** When `storyMarkSiblingsRead == true` (default), marking a collapsed lead article read (or Mark-all-as-read) also marks its non-split sibling articles read via the existing `ArticleDao` write path (bumping `stateVersion` properly per S18a).

### T26 — Deferred Extension Seam: AI Keywords
AI Keywords are intentionally excluded from `SPEC-TRIAGE-v1`. If added later (a future `SPEC-KEYWORDS-v1`):
- Adds `keyword` + `article_keyword` tables;
- Populates the existing `keywords = 0.0` term in `RankCalculator` (`T13`);
- Enables the `targetKind = "keyword"` branch already modeled in `taste_change` (`T1`, `T19`) and the `Not my topic` vote signal (`T19`).

---

## 9. Compatibility, Failure Model, Security, Conformance & Amendments

### T27 — Cross-Wave Compatibility (Waves E, F, G & `SPEC-EXTRACT-v1`)
- **Wave E (Updates & Diffs):** Zero modifications to `UpdateDetection.kt`, `DiffPane.kt`, or `storeEntries`. Triage never touches `rawDescription`/`originalContent`/`isUpdated`.
- **Wave F (Offline Downloads):** Zero modifications to `DownloadHtmlSanitizer`, `DownloadStore`, or `OfflineArticleWebView`. One additive filter in `DownloadWorker` bulk prefetch: when `triageEnabled && gateEnabled`, auto-queued bulk downloads skip gated-out articles (explicit manual downloads always work).
- **Wave G (Migration/OPML):** Zero changes to migration export/import format. Imported historical articles carry `date < triageEnabledSince` so they are never auto-billed.
- **`SPEC-EXTRACT-v1`:** `ExtractCoordinator` and `ReaderWorker` are untouched; `TriageWorker` simply reads `article.fullContent ?: article.rawDescription` downstream of `ReaderWorker`.

### T28 — Failure Model & Security Invariants
- **Fail open, never block reading:** Every AI/Jev/network/parse/budget failure leaves articles visible in the stream and logs a sanitized message via Timber (`RLog`). No blocking dialogs or error walls.
- **Offline resilience:** Without network connectivity, `TriageWorker` waits cleanly under WorkManager constraints; all already-scored articles, live threshold filtering, *For You* ranking, Taste Reviews, and Story viewing work 100% offline.
- **Privacy & TLS:** Article text is sent ONLY when the user explicitly enables AI Triage and ONLY to the configured endpoint (`AiSummarySettings.baseUrl`). Plain HTTP is rejected for all non-local hosts (`T3`). Zero telemetry.

### T29 — S36 (Dependencies) & S37 (Material 3 Expressive) Posture
- **S36:** Zero new Gradle dependencies across Waves T1–T6. All HTTP/JSON/DB/Worker tests use injected transport/clock fakes and existing `junit`, `mockito`, `work-testing`, `room-testing`, `sqlite-jdbc`.
- **S37:** All new surfaces (AI settings screens, Sort/Bounds bottom sheet, *Why?* breakdown sheet, Story Coverage sheet, opt-in score bars/check icons) use existing M3 Expressive components (`RYScaffold`, `ModalBottomSheet`, `FilterChip`, `Slider`, `RYSwitch`, `FeedbackIconButton`), semantic `MaterialTheme.colorScheme` tokens (zero hardcoded `Color(0x...)` in feature code), ≥48 dp touch targets, reduced-motion compliance, and full TalkBack semantics.

### T30 — Mandatory Acceptance Tests (Named, Per Wave)
Every behavior-carrying wave enforces REDCHECK (mutate production code → test red → restore → green) and passes `scripts/gate.sh`:
- **Wave T1:** `OpenRouterDecisionsClientTest`, `AiBudgetGuardTest`, `AiTriageSettingsStoreTest` (JVM); `Migration11To12Test` (instrumented, schema match vs `12.json` + v11 data preserved).
- **Wave T2:** `TriagePromptsTest`, `TriageParserTest`, `GatePolicyTest`, `TriageWorkerTest` (`TestListenableWorkerBuilder`), `ScopeSqlGateTest`, `FlowArticleListScoresPreferenceTest` (JVM); `ArticleDaoTriageTest` (instrumented, cascade delete + live threshold query).
- **Wave T3:** `RankCalculatorTest` (parity vs Hotaru reference values, null-neutrality, epoch invariance), `ArticlePagingListRankingTest` (S25a stability + Prev/Next under `FOR_YOU`/bounds).
- **Wave T4:** `TasteExamplesTest` (90d window, 1-per-feed cap, alternating order), `TasteReviewServiceTest` (vote signals, auto-nudge vs proposal thresholds, idempotent window, undo restoration, agreement rate).
- **Wave T5:** `UserCheckPolicyTest` (10-check cap, fingerprint invalidation on semantic edit vs preservation on cosmetic edit, `_applies < 0.5` hiding), `CheckPromptsAndParsingTest` (Jev + chat fallback parity), `CheckPreviewServiceTest` (unsaved, 50/24h cap, budget check).
- **Wave T6:** `StoryDedupeServiceTest` (canonical URL free merge, FTS shortlist rules, Jev `same >= 0.50 && sufficient >= 0.80` gate, sequential oldest-first within batch), `StoryCollapsePagingTest` (earliest-visible lead, `userSplit` restore, `storyMarkSiblingsRead` toggle, D13 non-destructive pin asserting row count unchanged).

### T31 — Observable State Table
- **Triage:** `disabled(default) | pending(unscored, visible) | done(scored; passed or gated-out live) | skipped(budget/muted/disabled) | failed(retrying 2m→5m→15m, fail-open) | failed-terminal(3 retries exhausted, manual re-score available)`
- **Budget:** `within-budget | cap-reached(paid background stages skipped; reading/ranking/taste unaffected)`
- **Stream Sort:** `chronological(default) | for-you(ranked + Why?) | score-sorted(Signal/Facts/LeastHype, nulls last)`
- **Taste Change:** `applied(undoable) | proposed(awaiting Apply/Dismiss) | undone | dismissed`
- **Story Membership:** `standalone | collapsed-lead(+N sources) | collapsed-sibling(visible in Story sheet/search/starred) | split(standalone override)`

### T32 — `SPEC-v1` & `APPROVED-DIRECTION` Amendment Registry (§15 Process)
This specification registers the following formal amendments upon acceptance on `feedbucket-native`:
1. **`APPROVED-DIRECTION` D13 (deferred AI ranking & non-destructive duplicate collapsing):** Lifted for the opt-in, explicitly specced features in Waves T1–T6; **D13's prohibition on destructive deduplication remains strictly binding** (`T23`).
2. **`SPEC-v1` S1 (post-v1 schema evolution):** Adds a single consolidated post-v1 feature migration `MIGRATION_11_12` (`version = 12`) in Wave T1 (`T1`), following the `MIGRATION_8_9` / `MIGRATION_10_11` post-v1 precedent.
3. **`SPEC-v1` S15 (view matrix):** Extends `ScopeSql` with the `filtered` view and the opt-in Gate predicate on `unread`/`all` views (`T10`); `starred` and `recentlyRead` invariants are unchanged.
4. **`SPEC-v1` S25a (`ListGeneration` ordering):** Permits Kotlin-computed `RankCalculator` ordering and non-destructive story collapse during `ListGeneration` roll when opt-in sort/dedupe modes are active (`T14`, `T25`); both halves of the sticky-generation contract (read-state immutability + refresh roll) remain strictly enforced.
5. **`SPEC-v1` §12 (defaults):** Registers the new opt-in defaults in **T5** (notably `triageEnabled = false`, `dedupeEnabled = false`, `flowArticleListScores = OFF`), preserving zero-AI behavior for new and upgraded installs.
