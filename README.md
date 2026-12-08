# IAPC – RAG platform

Team V²: Lixandru Valentina Mariana, Palatka Vanessa.

Spring Boot 4 + Spring AI microservices with PostgreSQL/pgvector, Eureka and Spring Cloud Gateway.
Epic 1 (RAG) is due on **December 7**.

## Services

| Module | What it does | Local port | Tasks (owner) |
|---|---|---|---|
| `rag-common` | Shared library: chunk metadata contract, PDF extraction, cleaning, chunking | – | – |
| `eureka-server` | Service registry | 8761 | – |
| `api-gateway` | Single entry point, routes by service name | 8080 | – |
| `ingest-static` | Story 1: static PDF ingestion | 8081 | T1, T2 (Vanessa) |
| `ingest-dynamic` | Story 2: Internet ingestion, versioning | 8082 | T1, T2 (Valentina) |
| `retrieval-pre` | Story 3: metadata filters, query normalization | 8083 | T1, T2 (Vanessa) |
| `retrieval-post` | Story 4: reranking, neighbor stitching | 8084 | T1, T2 (Valentina) |

Story 4 also runs a `reranker` container (Hugging Face Text Embeddings Inference) that serves the cross-encoder.

In Docker every service listens on 8080 inside its container and is reached through the gateway:
`http://localhost:8080/<module>/...`, for example `POST http://localhost:8080/ingest-static/ingest/static/run`.

## Getting started

Prerequisites: JDK 21 and Docker.

```bash
cp .env.example .env          # then fill in POSTGRES_PASSWORD and LLM_API_KEY
docker compose up --build -d  # everything in Docker
docker compose ps             # all services should become "healthy"
```

If Docker reports that port 5432 is not available (a local PostgreSQL, or a port reserved by Windows),
set `POSTGRES_PORT=5433` in `.env`; the services still use 5432 inside the Docker network.

To work on one service from the IDE, start only the infrastructure in Docker and run the service's
`*Application` class with the **repository root as working directory** (so `.env` and `./resources` are found):

```bash
docker compose up -d pgvector eureka-server
```

## Build and tests

Always build from the repository root (the modules depend on `rag-common`):

```bash
./mvnw verify                          # all modules (Windows: mvnw.cmd verify)
./mvnw -pl ingest-static -am verify    # one module and what it depends on
```

Unit tests need no infrastructure. Context-based integration tests are **skipped** unless `RUN_INTEGRATION_TESTS=true`
is set, so a plain `./mvnw verify` (and the GitHub Actions build) does not run them. They need PostgreSQL, so start
it first; they stub vector-store writes and make no LLM API calls:

```bash
docker compose up -d pgvector
RUN_INTEGRATION_TESTS=true ./mvnw -pl ingest-static -am test
# Windows PowerShell: $env:RUN_INTEGRATION_TESTS="true"; .\mvnw.cmd -pl ingest-static -am test
```

`ChunkWriterUpdateIntegrationTest` covers the Story 1 update process against the real database: the chunk count
after an update, the version increment, skipping an unchanged file, and a failure mid-update leaving the previous
version intact. Check that its report says `Tests run: 6, ... Skipped: 0`; skipped means the variable was not set.
GitHub Actions runs `mvn verify` on every pull request.

## Configuration

All settings come from environment variables with the same names locally and in Docker; `.env.example` lists
and documents every one of them. Never commit `.env`. Add any new setting to `.env.example` in the same PR.

### Chunking and embedding settings

| Variable | Default | Meaning |
|---|---|---|
| `CHUNK_SIZE` | `800` | Maximum chunk size, in **tokens** (cl100k_base). The splitter cuts at headings, paragraphs and sentences, so most chunks are shorter. |
| `CHUNK_OVERLAP` | `100` | Tokens repeated from the end of one chunk at the start of the next, so a sentence cut at a boundary keeps its context. Must be smaller than `CHUNK_SIZE`. |
| `EMBEDDING_MODEL` | `text-embedding-3-small` | Model used to embed the chunks (Spring AI `spring.ai.openai.embedding.options.model`). |
| `EMBEDDING_DIMENSIONS` | `1536` | Vector size of the `vector_store.embedding` column. It must match the model. |
| `PDF_LAYOUT_MODE` | `LEGACY` | Static PDF extraction: `LEGACY` keeps the plain PDFBox ordering; `AUTO` detects columns and tables per page (recommended for multi-column and table PDFs). |

The values used are written into every chunk (`chunk_size`, `chunk_overlap`, `embedding_model`) and into its
`ingest_fingerprint`. Changing `CHUNK_SIZE`, `CHUNK_OVERLAP`, `EMBEDDING_MODEL` or `PDF_LAYOUT_MODE` therefore
re-indexes every PDF on the next `POST /ingest/static/run`, with no need to clear the database. The documents keep
their version number, because their content did not change.

Changing `EMBEDDING_DIMENSIONS` is different: the column type changes, so the `vector_store` table has to be
recreated (`docker compose down -v` drops the database volume) before ingesting again.

## Chunk metadata contract

Every chunk in `vector_store.metadata` carries these keys (constants in `rag-common`, class `ChunkMetadata`).
Add a key there before using it in any service.

| Key | Meaning |
|---|---|
| `doc_id` | Stable document id (file name for static PDFs) |
| `version`, `is_latest` | Document version (from 1); only the newest version has `is_latest=true` |
| `chunk_index`, `total_chunks` | Position of the chunk in its document version (0-based) and chunk count |
| `page`, `page_end` | First and last page of the chunk (1-based) |
| `source`, `source_type` | Name shown in citations; `static` or `dynamic` |
| `source_url`, `fetched_at`, `title` | Story 2: origin URL, fetch time, page title (when there is one) |
| `valid_from`, `valid_to` | Story 2: when the version became valid, and when a newer version replaced it (absent on the latest) |
| `checksum`, `ingest_fingerprint` | SHA-256 of the content; checksum plus settings, used to skip unchanged files |
| `embedding_model`, `chunk_size`, `chunk_overlap`, `ingested_at` | How and when the chunk was produced |

## Story 1 endpoints (`ingest-static`)

| Method | Path | Purpose |
|---|---|---|
| POST | `/ingest/static/run` | Ingest every PDF in `INGEST_RESOURCES_DIR`; unchanged files are skipped |
| GET | `/ingest/static/sample?n=20` | Random chunks of the static PDFs with quality flags, for the manual check |
| GET | `/ingest/static/status` | Service status |

How a run treats each PDF in the folder (`doc_id` is the file name):

- **new file**: stored as version 1 (`ingested_new`);
- **unchanged file**: same SHA-256 checksum and same settings, so it is skipped without being parsed (`skipped_unchanged`);
- **changed file** (different checksum, even a single changed word): stored as version N+1 (`updated`);
- **same file, settings changed**: re-indexed with its version kept (`updated`).

The response's `versions` field gives the current version of every file. An update deletes the old chunks and
stores the new ones in one transaction, under a per-document lock. A query sees either the old chunks or the new
ones, never a mix and never nothing; if the update fails, the transaction rolls back and the previous version stays.
Static PDFs keep only their latest version, unlike Story 2 sources.

To check it by hand: change a word in a PDF in `resources/`, call `POST /ingest/static/run`, and the file is
listed under `updated` with its version raised by one.

## Story 2 endpoints (`ingest-dynamic`)

| Method | Path | Purpose |
|---|---|---|
| POST | `/ingest/dynamic/run` | Ingest the sources in the JSON body, or the configured `app.ingest.sources` when there is no body |
| GET | `/ingest/dynamic/search?q=...&k=5` | Semantic search over the latest version of every document |
| GET | `/ingest/dynamic/search?q=...&doc_id=...&version=1` | The same search over one specific (older) version |
| GET | `/ingest/dynamic/status` | Service status, allowed domains and number of configured sources |

A source is either a URL (web page, PDF, text or Markdown file) or a GitHub repository's documentation files:

```bash
curl -X POST http://localhost:8080/ingest-dynamic/ingest/dynamic/run -H "Content-Type: application/json" -d '[
  {"url": "https://en.wikipedia.org/wiki/Deposit_insurance"},
  {"url": "https://www.brd.ro/_files/pdf/Formular_pentru_informatii_oferite_deponentilor.pdf"},
  {"repo": "pgvector/pgvector", "ref": "master", "paths": ["README.md"]}
]'
```

The response lists the sources that were ingested for the first time (`ingested`), stored as a new version
(`newVersions`), re-indexed (`reindexed`), skipped as unchanged (`unchanged`), and the ones that failed with the
reason (`failed`); a failed source never stops the rest of the batch. Every chunk stores `source_url`, `fetched_at`,
`valid_from` and, for web pages, `title` (see the metadata contract above). `doc_id` is the source URL; for
repository files it is the file's GitHub page.

What happens to a source:

1. **Fetch** (`SafeHttpFetcher`): HTTPS only, the host must be on `INGEST_ALLOWED_DOMAINS` and must not resolve to
   a loopback, private, link-local or metadata address. Redirects (at most 3) are checked the same way. Requests time
   out after `INGEST_TIMEOUT_SECONDS`; bodies over `INGEST_MAX_SIZE_MB` and content types other than HTML, PDF,
   plain text and Markdown are rejected.
2. **Extract**: web pages lose navigation, headers, footers, sidebars, cookie banners, scripts and forms
   (`HtmlTextExtractor`); Markdown loses badges, images, link targets and HTML (`MarkdownText`); PDFs use the same
   extractor as Story 1.
3. **Split and store**: the same structure-aware splitter as Story 1, then versioning (Task 2):
   - new source: stored as version 1;
   - same content and settings: skipped;
   - **content changed**: stored as version N+1 with `is_latest=true` and `valid_from` = fetch time; the previous
     version stays in the store with `is_latest=false` and `valid_to` = the same time;
   - same content, settings changed (chunking, embedding model, pipeline version): the latest version is re-indexed
     in place, without a new version number.

   Both writes are atomic under a per-document lock, so a query never sees two latest versions or none.

Queries see only latest versions unless they ask for one: the rule is `VersionSelector` in `rag-common`
(`latest()` by default, `version(docId, n)` on request), so retrieval in Story 3 applies the same default.

`ingest-dynamic` writes to the `vector_store` table created by `ingest-static`, so start `ingest-static` first.

## Story 3 endpoints (`retrieval-pre`)

| Method | Path | Purpose |
|---|---|---|
| GET | `/retrieval/search?q=...&k=10&<filters>` | Similarity search restricted by metadata filters |
| GET | `/retrieval/filters` | The filterable fields, their types and operators, and the syntax |

Through the gateway: `http://localhost:8080/retrieval-pre/retrieval/search?q=...`.

### Safe metadata filtering (Task 1)

Every query parameter other than `q` (search text), `k` (results, 1-50, default `RETRIEVAL_TOP_K`) and `match`
is a filter:

| Syntax | Meaning | Example |
|---|---|---|
| `field=value` | equals | `source_type=static` |
| `field_<op>=value`, op in `eq ne gt gte lt lte` | comparison | `page_gte=3&page_lte=9` |
| `field_in=a,b` / `field_nin=a,b` | any / none of the values | `doc_id_in=a.pdf,b.pdf` |
| `match=all` (default) / `match=any` | combine the filters with AND / OR | `match=any&doc_id=a.pdf&page_gte=12` |

Filterable fields (the whitelist, `FilterField`): `doc_id`, `source`, `source_type` (`static`/`dynamic`),
`source_url`, `title`, `embedding_model` (text: `eq ne in nin`); `page`, `page_end`, `chunk_index`, `version`
(whole numbers: all operators); `is_latest` (`true`/`false`: `eq ne`).

How it stays safe:

- the parameters are parsed into a validated `MetadataFilter` object (whitelisted field, operator allowed for the
  field's type, value converted to that type), and the vector-store filter is built from that object with Spring
  AI's `FilterExpressionBuilder`. A request string is never passed on as a filter; a hostile value such as
  `x" || $.source_type == "static` stays a plain text value that matches nothing;
- anything else (unknown field or operator, wrong type, empty, repeated or overlong value) is answered with
  **400**, listing every problem plus the valid fields and operators;
- no filter means the standard flow: only the latest version of each document (`is_latest == true`). A filter that
  names `version` or `is_latest` chooses the version itself.

The response echoes the parsed `filter` and the `applied_filter`, e.g.
`(source_type == 'static' AND page >= 3) AND is_latest == true`. `SIMILARITY_THRESHOLD` (default 0.30) drops weak
matches; with `text-embedding-3-small` even good matches score about 0.5-0.7.

### Query normalization (Task 2)

Before it is embedded, the text in `q` goes through `QueryNormalizer`. Courtesy words add nothing to a semantic
search, so they are removed. The rules run in this order, each one compiled once (`QueryRules`):

1. `unicode-nfkc`: full-width and compatibility characters become plain ones (`？` → `?`, non-breaking space → space);
2. `romanian-comma-below`: `ş ţ` (cedilla) → `ș ț`, the spelling used in the documents;
3. `remove-invisible-characters`: zero-width and other format characters are dropped;
4. `control-characters-to-spaces`: newlines, tabs and other control characters become spaces;
5. `collapse-whitespace`: runs of whitespace become one space, and the ends are trimmed;
6. `strip-polite-prefixes`: greetings and courtesy phrases at the start, in English and Romanian, with or without
   diacritics: *Hi, could you please tell me…*, *Bună ziua, aș vrea să știu…*, *Vă rog să-mi spuneți…*;
7. `strip-trailing-question-marks-and-polite-words`: `? ! , ; :` and courtesy words at the end: *…, please?*,
   *…? Thanks!*, *…, vă rog?*;
8. `collapse-whitespace` again.

Example: `Hi, could you please tell me the deposit guarantee limit??` is searched as
`the deposit guarantee limit`. Text that is not a courtesy phrase is kept: *Can you withdraw cash abroad?* keeps
*Can you*, and *Hello Kitty card fees* keeps *Hello*, because a greeting is removed only when punctuation or a
courtesy phrase follows it. If nothing would be left (*Please?*), only rules 1-5 apply.

- **Idempotent:** `normalize(normalize(q)) == normalize(q)`. Every rule and the whole chain are tested on 5,000
  random inputs.
- **ReDoS-safe:** no pattern has nested quantifiers. Prefixes are matched only at a known position, and suffixes
  only in a short window at the end, so the work is linear in the length of the query. `QueryNormalizerRedosTest`
  feeds 18 adversarial inputs of 100,000+ characters, and each must finish within 500 ms. A naive
  `[\s?!]+$` takes about 6 s on 80,000 characters.
- **Original preserved:** every search logs
  `query normalized: original="..." normalized="..." rules=[...]`. The original is escaped (`\n`, `\"`, `\u0000`),
  so a query cannot forge log lines. The response also returns `query` (the original), `normalized_query` and
  `normalization_rules`.

## Story 4 endpoints (`retrieval-post`)

| Method | Path | Purpose |
|---|---|---|
| GET | `/retrieval/context?q=...&<filters>` | Top-20 from the vector search, reranked to the top 5, stitched into context blocks |
| GET | `/retrieval/context?q=...&rerank=false` | The same without the reranker (vector-search order), to compare |
| POST | `/retrieval/eval/rerank` | Golden set: recall@k and MRR@k with and without reranking, and the reranker's latency |
| GET | `/retrieval/status` | Settings, and the model the reranker container actually serves |

Through the gateway: `http://localhost:8080/retrieval-post/retrieval/context?q=...`. Optional parameters: `k` (kept
after reranking, 1-20, default `RERANK_TOP_K`=5), `n` (retrieved before reranking, k-50, default
`RERANK_CANDIDATES`=20), `budget` (tokens of the stitched context, default `STITCH_TOKEN_BUDGET`=2000) and `rerank`.
Every other parameter is a Story 3 filter and is passed on to retrieval-pre unchanged (for example
`source_type=static`), so the query is normalized and filtered exactly as in Story 3: by default only the latest
version of each document is searched.

A request goes through three steps:

1. **Candidates**: retrieval-pre returns the top-N chunks for the question (found through Eureka).
2. **Rerank (Task 1)**: a cross-encoder reads the question together with each chunk, scores it, and the best k are
   kept. The response shows each result's `rank`, its `original_rank` in the vector search, `rerank_score` and
   `vector_score`.
3. **Stitch (Task 2)**: each kept chunk is extended with its neighbors and merged into `context.blocks` within the
   token budget.

### Reranker (Task 1)

- **Model**: [`BAAI/bge-reranker-base`](https://huggingface.co/BAAI/bge-reranker-base), a multilingual
  (XLM-RoBERTa) cross-encoder under the MIT license, served by Text Embeddings Inference
  (`ghcr.io/huggingface/text-embeddings-inference:cpu-1.9`) in the `reranker` container.
- **Pinned version**: the container loads revision `2cfc18c9415c912f9d8155881c133215df768a70` of the model
  (`RERANKER_MODEL_REVISION`). `GET /retrieval/status` shows the model and revision it actually serves, and
  `"pinned": true` when they match the configuration.
- **First start**: the container downloads the model (about 1.1 GB) into the `reranker-models` volume; later starts
  reuse it. Until it is ready, requests still work with the vector-search order.
- **Fallback**: if the reranker is down, slower than `RERANK_TIMEOUT_SECONDS` (30) or answers something invalid,
  the original order is kept. The response then has `reranker.applied: false` and a `fallback_reason`, and a
  warning is logged. `RERANK_ENABLED=false` switches the reranker off.
- **Long chunks**: the model reads at most 512 tokens (about 1,800 characters), while chunks have up to 800. A
  longer chunk is therefore scored on its most relevant window of 1,600 characters (`RERANK_MAX_PASSAGE_CHARS`):
  the window with the most words of the question (`PassageSelector`). Without it, an answer near the end of a chunk
  was cut off before the model could read it. The full chunk is still returned.
- **Memory**: the `reranker` container may use up to 4 GB; with 2 GB it was killed while loading the model.
- **Latency**: every response reports `reranker.latency_ms`, and the evaluation reports the average, p50, p95 and
  maximum. See the results below.

### Neighbor stitching (Task 2)

- Each kept chunk is extended with the chunks just before and after it (`chunk_index` ± `STITCH_WINDOW`, default
  1). The neighbors are read from `vector_store` with the same `doc_id` **and** `version` as the hit, so stitching
  never crosses document boundaries and never mixes two versions of a document.
- Consecutive chunks are merged into one block. The splitter repeats the end of each chunk at the start of the next
  one (`CHUNK_OVERLAP`); that repeated text is found exactly and kept only once.
- The token budget is never exceeded. The kept chunks are placed first, best rank first. Then neighbors are added,
  again best hit first, only while they fit. A hit that does not fit is left out and listed in
  `context.skipped_hits`.
- The first chunk of a document has no previous neighbor, the last one has no next neighbor, and a single-chunk
  document is returned as it is. If the neighbors cannot be read, the hit is still returned and
  `context.warnings` says why.
- Each block has `doc_id`, `version`, `source`, its chunk range (`chunk_from`-`chunk_to`), its pages
  (`page_start`-`page_end`), the ranks of the hits inside it (`hit_ranks`) and its `tokens`.

### Evaluation

The golden set
[`retrieval-post/src/main/resources/eval/golden-set.json`](retrieval-post/src/main/resources/eval/golden-set.json)
has 30 questions, in English and Romanian, about the five PDFs in `resources/` and the three Story 2 sources. Each
question lists the documents that answer it and a phrase from the answering passage. A retrieved chunk counts as
relevant when it comes from one of those documents and contains the phrase (case and spacing are ignored).

For every question the same top-20 candidates are scored twice: in vector order and after reranking.

- **recall@k**: the share of questions with at least one relevant chunk in the top k.
- **MRR@k**: the average of 1 / the rank of the first relevant chunk in the top k, or 0 when there is none.
- **candidate_recall**: the share of questions with a relevant chunk anywhere in the top 20. Reranking only
  reorders the candidates, so this is the most it can reach.

To run it, ingest first (Story 1 `POST /ingest-static/ingest/static/run` and Story 2
`POST /ingest-dynamic/ingest/dynamic/run`). Check that `.env` has `SIMILARITY_THRESHOLD=0.30` as in
`.env.example`: an older `.env` with 0.70 makes retrieval-pre return almost nothing, and the report then shows those
questions under `no_candidates`. Then:

```bash
curl -X POST "http://localhost:8080/retrieval-post/retrieval/eval/rerank"
```

#### Results

Run on 8 December 2026: 30 questions, top 20 candidates, top 5 kept, `BAAI/bge-reranker-base` at the pinned
revision, CPU only (Docker Desktop on a laptop).

| | recall@5 | MRR@5 | answer ranked first |
|---|---|---|---|
| Vector search only | 1.000 | 0.801 | 20 of 30 |
| With the reranker | 1.000 | **0.942** | **27 of 30** |
| Change | 0 | +0.141 | +7 |

- Every answer was already in the vector top 5, so recall@5 cannot rise; the reranker moves the answer up. For
  example *Singapore* went from rank 5 to 1, and the coverage limit and the euro-coin commission from 3 to 1. One
  question lost ground: *Is there an extra fee for urgent payments?* went from 1 to 4.
- An earlier version of the golden set accepted only "40 bps" for the loan-spread question, although the paper also
  writes "40 basis points"; that run reported recall@5 0.967 and MRR@5 0.768 without reranking. The answer phrases
  are worth checking whenever a question seems to fail.
- Before long chunks were scored on their most relevant window, the same run gave recall@5 0.933 and MRR@5 0.792:
  answers near the end of a chunk were cut off at the model's 512 tokens.
- **Added latency**: reranking 20 candidates on CPU takes 3-4 s on average per request (p95 4-5.4 s over two runs,
  one outlier of 13 s), and well under a second when retrieval returns only a few candidates. `RERANK_CANDIDATES`
  trades recall for speed; a GPU would cut it to tens of milliseconds.
- No fallbacks and no questions without candidates.

## Demo: Postman collection for Stories 1 and 3

[`postman/IAPC-story1-story3.postman_collection.json`](postman/IAPC-story1-story3.postman_collection.json)
demonstrates every requirement of Story 1 and Story 3. It has 28 requests, all through the gateway
(`{{gateway}}`, default `http://localhost:8080`), and each one has tests.

| Folder | What it shows |
|---|---|
| Story 1 / Task 1 | end-to-end ingestion with the settings in use; a second run that writes nothing (no duplicates); 20 random chunks with quality flags and the full metadata schema; a fee table stored row by row, a multi-page table with its header, a multi-column PDF read in order |
| Story 1 / Task 2 | a run after a PDF has changed: the file is `updated` with its version one higher and the others are skipped; one version and one checksum per document afterwards |
| Story 3 / Task 1 | filters: none (standard flow), one field, AND, IN, OR (`match=any`), NOT IN, explicit version; 400 for an unknown field, a disallowed operator, a wrong type and a repeated parameter; an injection attempt |
| Story 3 / Task 2 | normalization in English and Romanian, a trailing *please*, text that is already normal, and *Can you…* kept when it is the question itself |

To run it:

1. Start everything with `docker compose up -d`, with `LLM_API_KEY` set in `.env` and the demo PDFs in `resources/`.
2. Import the file in Postman. Run the folders in order, because Story 1 ingests what Story 3 searches.
3. Use the Collection Runner, or `npx newman run postman/IAPC-story1-story3.postman_collection.json`.

To show an update (request 1.5): keep a copy of a PDF from `resources/`, change one word in it, then send 1.5.
Put the original back and send 1.5 again. Without a change, 1.5 only checks that nothing was re-ingested.

## Demo: Postman collection for Stories 2 and 4

[`postman/IAPC-story2-story4.postman_collection.json`](postman/IAPC-story2-story4.postman_collection.json)
demonstrates Story 2 and Story 4 the same way: 21 requests through the gateway, each with tests.

| Folder | What it shows |
|---|---|
| Story 2 / Task 1 | the allowlist; ingestion of a web page, a remote PDF and a repository README; a second run that skips unchanged sources; a batch in which two bad sources fail with their reason and the good one is still processed; clean text from each kind of source |
| Story 2 / Task 2 | the default search sees only the latest version; an older version on request, with `valid_to`; 400 for an invalid `k` |
| Story 4 / Task 1 | the reranker serves the pinned model; the top 20 reranked to the top 5, compared with the vector order; Story 3 filters passed on; 400 for invalid parameters; the golden-set evaluation; the vector order kept when the reranker is stopped (manual) |
| Story 4 / Task 2 | a hit stitched with its neighbors and the overlap kept once; a single-chunk document; the token budget; no block mixing documents |

Run it after the Story 1 and 3 collection, which ingests the PDFs. Request 4.1.5 (the evaluation) takes 1-3 minutes.
Request 4.1.6 needs `docker compose stop reranker` before it and `docker compose start reranker` after it.

## How we work

1. One branch per task, e.g. `s2-t1-internet-ingestion`. No direct pushes to `main`.
2. Open a pull request; the PR template contains the definition of done.
3. The other team member reviews; merge only when CI is green.


