---
applyTo: "src/hpc-web/**"
---

<!-- Generated from src/hpc-web/.github/copilot-instructions.md by .github/scripts/sync-copilot-instructions.sh. Do not edit;
     edit the source and rerun the script. Relative paths below are relative to src/hpc-web/. -->

# HPC-DME Web UI (hpc-web) – Copilot Instructions

Web UI for NCI's HPC Data Management Environment (HPC-DME). Spring Boot 3 (Java 21) application that is a
**REST client of `hpc-server`** – it never accesses the database, iRODS, or storage back ends directly.

It serves two front ends:
- **Next.js 15 / React 19** app in `hpc-web-frontend/` – **all new UI work goes here**.
- **Legacy Thymeleaf** pages (`src/main/resources/templates/`, controllers in `gov.nih.nci.hpc.web.controller`) –
  maintenance only (bug fixes, small changes needed by API changes); do not add new Thymeleaf pages.

Spec-Driven Development uses Spec Kit at the repo root: constitution in `../../.specify/memory/constitution.md`
(see Principle VII for client rules), feature specs in `../../specs/HPCDATAMGM-<id>/`. Follow the Spec Kit
conventions in `../../.github/copilot-instructions.md`. The API server is in `../hpc-server`.

## Build & Run
- Full build: `mvn clean install` (from this directory). The `frontend-maven-plugin` installs Node v22.15.0 /
  npm 10.9.2 into `target/`, runs `npm install` and `npm run build` in `hpc-web-frontend/` (static export,
  `output: 'export'` → `hpc-web-frontend/out/`), and the build copies `out/` into `target/classes/static`.
- Depends on `hpc-server` artifacts `hpc-dto`, `hpc-client`, `hpc-domain-types` at `${api.version}` (same as the
  release version). After changing the API, install them first: `mvn -DskipTests install` in `../hpc-server`.
- `src/main/resources/application.properties` is **generated** (not tracked) at `generate-resources` by
  concatenating `src/main/resources/appconfigs/common.conf` with `<profile>-env.conf`. Edit the `.conf` files,
  never `application.properties`. Profiles: `local` (default), `dev`, `preprod`, `prod` (e.g. `-Pdev`).
- Frontend-only dev loop: `cd hpc-web-frontend && npm run dev`; lint with `npm run lint`.
  - `NEXT_PUBLIC_DME_WEB_URL` (in `.env` / `.env.development`) points to the running hpc-web; CORS for `/api/**`
    is allowed from `gov.nih.nci.hpc.web.frontend.server` (`HpcWebConfig`).
  - `NEXT_PUBLIC_DME_USE_EXTERNAL_API=false` makes pages read mock data from `hpc-web-frontend/public/*.json`
    instead of calling `/api/**`; keep the mock JSON in sync when changing an `/api` response shape.
- Tests: `mvn test` (currently only `HpcWebApplicationTests`). Add tests for new non-trivial Java logic.

## Architecture
- **Calling hpc-server**: use `gov.nih.nci.hpc.web.util.HpcClientUtil` (CXF `WebClient`) with endpoint URLs from
  the `gov.nih.nci.hpc.server.*` properties in `appconfigs/*.conf`. Exchange `hpc-dto` request/response types and
  `hpc-domain-types`; **never** depend on `hpc-domain-model` or server internals.
- **Thymeleaf (legacy)**: `Hpc*Controller` classes extend `AbstractHpcController`; view/form models live in
  `gov.nih.nci.hpc.web.model`; shared helpers in `gov.nih.nci.hpc.web.util`.
- **Next.js (new UI)**: JavaScript (not TypeScript), App Router – one folder per page under
  `hpc-web-frontend/app/<page>/page.js`, shared components/context in `app/` and `app/global/`. Styling with
  Bootstrap 5 + Tailwind 4, tables with AG Grid, icons with Font Awesome.
  - The browser calls JSON endpoints in hpc-web under `/api/**` (e.g. `HpcUnifiedBrowseController` →
    `/api/global`, `HpcCalculateTotalSizeController` → `/api/usage`, `HpcSessionController` → `/api/sessionMap`),
    which in turn call hpc-server. The browser never calls hpc-server directly.
  - Adding a page: create `app/<page>/page.js`, add the backing `/api/<page>` controller, and register the route
    in `NextStaticController` (it forwards only known exported pages, e.g. `/global`, `/usage`).
- **Third-party SDKs** (Google Drive / Cloud Storage, Box, Globus) are allowed only to let users browse or
  authorize **their own** external accounts; the actual data transfer is always requested from hpc-server.

## Coding Conventions
- Java: classes prefixed `Hpc`; same file header and Javadoc (`@author`) as hpc-server:
  ```java
  /**
   * HpcExample.java
   *
   * <p>Copyright SVG, Inc. Copyright Leidos Biomedical Research, Inc
   *
   * <p>Distributed under the OSI-approved BSD 3-Clause License. See
   * http://ncip.github.com/HPC/LICENSE.txt for details.
   */
  ```
- Logging: SLF4J; never log tokens, passwords, or session contents.
- Never commit real credentials in `appconfigs/*.conf`, `.env*`, or keystores.
- Keep behavior backward compatible for users; when an hpc-server API change affects the UI, update both the
  Next.js and the Thymeleaf usages in the same feature (or record the deferral in the spec).
