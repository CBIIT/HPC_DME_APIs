---
applyTo: "src/hpc-cli/**"
---

<!-- Generated from src/hpc-cli/.github/copilot-instructions.md by .github/scripts/sync-copilot-instructions.sh. Do not edit;
     edit the source and rerun the script. Relative paths below are relative to src/hpc-cli/. -->

# HPC-DME CLI (hpc-cli) – Copilot Instructions

Command-line client for NCI's HPC Data Management Environment (HPC-DME). Java 21, Spring Shell 1.2
(`org.springframework.shell.Bootstrap` main class). It is a **REST client of `hpc-server`** – it never accesses
the database, iRODS, or storage back ends directly.

Spec-Driven Development uses Spec Kit at the repo root: constitution in `../../.specify/memory/constitution.md`
(see Principle VII for client rules), feature specs in `../../specs/HPCDATAMGM-<id>/`. Follow the Spec Kit
conventions in `../../.github/copilot-instructions.md`. The API server is in `../hpc-server`.

## Build & Distribution
- Parent POM is `gov.nih.nci.hpc:hpc` (`../pom.xml`); the CLI depends on `hpc-dto` (and transitively
  `hpc-domain-types`, `hpc-common`) from hpc-server. Build order when those change:
  1. `mvn -N install` in `../` (parent POM)
  2. `mvn -DskipTests install` in `../hpc-server`
  3. `mvn -DskipTests clean install` here
- The `install` phase copies `hpc-cli-<version>.jar` to `../../utils/hpc-client/` and its dependencies to
  `../../utils/hpc-client/lib/`. These jars are **committed** and are what users run – rebuild and commit them
  whenever CLI code or its hpc-server dependencies change.
- `../../utils/version` holds `hpc.jar.version=hpc-cli-<version>.jar`; the banner version string is in
  `commands/HpcBannerProvider.java`. Both change with release version bumps.
- No unit tests exist yet; add JUnit tests for new non-trivial logic and verify commands manually against DEV.

## Layout (`gov.nih.nci.hpc.cli`)
- `commands/HPCCommands` – Spring Shell `@CliCommand` entry points (e.g. `getCollection`, `putDatafile`,
  `registerFromFilePath`, `downloadCollection`); plus banner/prompt/history providers.
- `HPCCmd*` / `HPCBatchClient` – command implementations, including CSV-driven batch operations.
- `util/` – `HpcClientUtil` (REST calls), `HpcConfigProperties`, CSV/log writers, exceptions.
- `globus/`, `local/`, `download/`, `csv/`, `domain/` – source-specific registration/download helpers.
- Runtime config is read from the file given by `-Dhpc.client.properties` (users' `hpcdme.properties`);
  defaults in `src/main/resources/config.properties`. Samples in `samples/`.

## utils scripts (`../../utils/scripts`)
- `dm_*` scripts are thin wrappers that `source $HPC_DM_UTILS/scripts/functions` and call a function of the same
  name. `functions` calls the REST API with `curl` or launches the CLI jar with `--cmdfile`.
- JSON request templates live in `../../utils/templates/`. Keep script headers (license block) consistent.

## Rules
- Use `hpc-dto` / `hpc-domain-types` only; **never** depend on `hpc-domain-model` or server internals.
- Third-party SDKs (e.g. Globus) only for acting on the user's **own** external accounts (e.g. listing an
  endpoint); data transfers are always requested from hpc-server.
- CLI command names/options and `dm_*` script arguments and output are a user-facing contract: keep them
  backward compatible (add, don't change/remove) unless a spec explicitly approves a breaking change.
- When an hpc-server API change affects the CLI or `dm_*` scripts, update them in the same feature (or record
  the deferral in the spec).
- Java: classes prefixed `Hpc`/`HPC`; use the standard HPC-DME file header and `@author` Javadoc; SLF4J logging;
  never log or commit tokens, passwords, or keystores with real credentials.

## Skills
- `.github/skills/hpc-cli` (this project): build, run, and smoke-test the CLI. Repo-wide skills are listed in the root `.github/copilot-instructions.md`.
