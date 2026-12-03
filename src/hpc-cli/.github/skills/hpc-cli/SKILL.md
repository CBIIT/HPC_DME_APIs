---
name: hpc-cli
description: Build and run the HPC DME Java CLI, inspect available commands, or run CLI tests. Use when the user asks to launch or test the CLI, run an HPC CLI command, or invokes hpc-cli.
---

Build and run the HPC DME command-line client in `CBIIT/HPC_DME_APIs`.

- Resolve paths relative to that repository's root, not the current working directory. If the repository is not available in the current workspace, ask for its location before proceeding.

- Work from `src/hpc-cli` for the packaged CLI, or from `src` for Maven reactor commands. The project requires Java 21.
- If the CLI artifact is missing or stale, build it from `src` with `mvn -B -pl hpc-cli -am package`. Read the CLI version from its POM and launch the resulting `src/hpc-cli/target/hpc-cli-<version>.jar`.
- The CLI is an interactive Spring Shell app. Start it with `java -jar target/hpc-cli-<version>.jar`; enter `help` to list active commands and `help <command>` for usage.
- Configuration is read from `hpc.properties` in the working directory by default. Check the configured server and auth settings before making a live request; do not print or expose credentials or tokens.
- For a smoke test, use `help` and `exit`, or a read-only command against a server and archive path the user is authorized to access. Never run upload, registration, permission, or delete operations without first confirming the exact command, target, and intended effect with the user.
- If the user asks to test code rather than connect to a live archive, check for CLI test sources first. The CLI currently has no test sources; when a JUnit test exists, run one class from `src` with `mvn -B -pl hpc-cli -am -Dtest=<TestClass> -Dsurefire.failIfNoSpecifiedTests=false package`.

Use the user's request to select the command. If no command is specified, run the non-mutating `help` and `exit` smoke test and report the result. If the requested operation needs a server, archive path, or other missing input, ask for that input before running it.
