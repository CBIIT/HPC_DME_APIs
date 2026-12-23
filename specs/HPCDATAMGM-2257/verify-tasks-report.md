# Verify Tasks Report: HPCDATAMGM-2257

> ⚠️ **FRESH SESSION ADVISORY**: For maximum reliability, run `/speckit-verify-tasks-run`
> in a **separate** agent session from the one that performed `/speckit-implement`.
> The implementing agent's context biases it toward confirming its own work.
>
> This run was performed by an independent verifier with no prior knowledge of the implementation.

| Field | Value |
|---|---|
| Date | 2026-12-19 |
| Feature dir | `specs/HPCDATAMGM-2257` |
| Branch | `features/HPCDATAMGM-2257` (HEAD `a510429541`) |
| Scope | `all` (default) |
| Base ref | `origin/master` (first match of origin/main, origin/master, …). The branch was cut from `origin/releases/3.33.0` (confirmed ancestor of HEAD; 38 commits ahead, all HPCDATAMGM-2256/2261 work and merges). All HPCDATAMGM-2257 work is **uncommitted**, so the effective evidence set is `git diff --name-only HEAD` + `git ls-files --others --exclude-standard`. |
| Shallow clone | No |
| Completed `[X]` tasks verified | 35 (T001–T030, T032–T034, T036, T038) |
| Out of scope (`[ ]`) | T031, T035, T037, T039, T040 |
| Ignored as evidence (pre-existing, unrelated) | `src/hpc-server/hpc-domain-model/pom.xml`, `src/hpc-server/hpc-dto/pom.xml`, `utils/hpc-client/*.jar`, `utils/hpc-client/lib/*.jar`, untracked Postman `Security/authenticate w- JWT.request.yaml` |

### Changed files (evidence set, feature-related)

Modified: `src/hpc-server/.github/copilot-instructions.md`, `HpcSecurityServiceImpl.java`,
`hpc-app-service-beans-configuration.xml`, `HpcSystemAccountLocatorTest.java`,
`HpcDataManagementConfigurationDAOImpl.java`, `HpcEncryptor.java` (dao),
`hpc-dao-impl-beans-configuration.xml`, `HpcUser.xsd`, `HpcUserTypes.xsd`,
`HpcLdapAuthenticationProxy.java`, `HpcSecretsProxy.java`, `HpcSecretsProxyImpl.java`,
`HpcLdapAuthenticationProxyImpl.java`, `hpc-integration-beans-configuration.xml`,
`HpcSecretsProxyImplTest.java`, `hpc-scheduler-migration-beans-configuration.xml`,
`hpc-scheduler-migration.properties`, `hpc-scheduler-beans-configuration.xml`,
`hpc-scheduler.properties`, `hpc-server.properties`, `hpc-ws-rs-test-mock.xml`.

Untracked: `HpcSecretsLoader.java`, `HpcSecretsLoaderTest.java`, `HpcSecurityServiceImplTest.java`,
`HpcOracleConnectionDAO.java`, `HpcOracleConnectionDAOImpl.java`, `HpcOracleDataSource.java`,
`HpcEncryptorTest.java`, `HpcOracleConnectionDAOImplTest.java`, `HpcOracleDataSourceTest.java`,
`ldap/impl/HpcLdapAuthenticationProxyImplTest.java`, `specs/HPCDATAMGM-2257/**`, the design doc `.docx`.

### Execution evidence gathered this run

Toolchain: Java 21.0.13.1 (Oracle), Apache Maven 3.9.9.

1. **`cd src/hpc-server && mvn -B clean install`** (full build incl. all unit tests; log written to a
   scratch file in `src/hpc-server/` and removed after extraction) — **exit status 0, `BUILD SUCCESS`**
   (total time 50.7 s). All 19 reactor modules `SUCCESS`.
   - Module surefire totals: `Tests run: 11` (hpc-common), `Tests run: 20` (hpc-dao-impl),
     `Tests run: 49` (hpc-integration-impl), `Tests run: 84` (hpc-app-service-impl),
     `Tests run: 54` (hpc-bus-service-impl) — all `Failures: 0, Errors: 0, Skipped: 0`.
   - Feature test classes: `HpcOracleDataSourceTest` 3/3, `HpcOracleConnectionDAOImplTest` 6/6,
     `HpcEncryptorTest` 4/4, `HpcLdapAuthenticationProxyImplTest` 4/4, `HpcSecretsProxyImplTest` 32/32,
     `HpcSecurityServiceImplTest` 3/3, `HpcSystemAccountLocatorTest` 7/7, `HpcSecretsLoaderTest` 6/6 — all pass.
   - Note: `hpc-ws-rs-test` reports `Tests are skipped.` — the Spring-context mock XML
     (`hpc-ws-rs-test-mock.xml`, T022) is therefore **not** exercised by this run; T022 was verified statically.
2. **quickstart.md § 1 leftover check** —
   `git grep -nE 'hpc\.dao\.oracle\.(username|password|encryptor\.key)|hpc\.integration\.ldap\.(username|password)|authenticationTokenSignatureKey|hpc\.service\.systemAccount\.aws\.' -- src/hpc-server`
   → **prints nothing (exit 1)**. Cross-checked with `grep -rn` (untracked files included, `target/`,
   `bin/`, `xjc-build/` excluded) over `src/hpc-server` and repo-wide `*.properties|*.xml|*.java|*.sh|*.yml`
   → no matches.
3. Not run (environment cannot / must not): DEV1 operations (secrets provisioning, key-hash check,
   token capture, deployment scenarios), AWS calls.

## Summary Scorecard

| Verdict | Count |
|---|---|
| ✅ VERIFIED | 33 (of which 1 `VERIFIED (by execution)`: T038) |
| 🔍 PARTIAL (code) | 1 |
| 🔍 PARTIAL (record) | 1 |
| ⚠️ WEAK | 0 |
| ❌ NOT_FOUND | 0 |
| ⏭️ SKIPPED | 0 |
| **Total** | **35** |

## Flagged Items

Ordered NOT_FOUND → PARTIAL (code) → PARTIAL (record) → WEAK.

### 1. T030 — 🔍 PARTIAL (code)

**Task**: On DEV1 before deploying, run quickstart.md § 2 (JWT key and Oracle key hash identically
across the 3 apps, Jira OI 1), provision `DEV/ORACLE`, `DEV/LDAP` and `DEV/JWT` by copying the current
values exactly, and save `OLD_TOKEN` (quickstart.md § 4).

| Layer | Result | Detail |
|---|---|---|
| 1 File existence | positive | `specs/HPCDATAMGM-2257/quickstart.md`, `contracts/secret-format.md` exist |
| 2 Git diff | positive | both untracked (new) — but they are the *instructions*, not evidence of execution |
| 3 Content | not_applicable | no code symbols |
| 4 Dead code | not_applicable | operational task |
| 5 Semantic | **negative** | ⚠️ Interpretive: this is an operational DEV1 task with no artifact in the tree. No record anywhere in `specs/HPCDATAMGM-2257/` (spec, plan, quickstart, research, checklists) or elsewhere of the key-hash check result, of the three secrets having been created, or of `OLD_TOKEN` having been captured (searched for `T030`, `OLD_TOKEN`, `provisioned`, `DEV/JWT`: only instruction text found). The verifier must not call AWS to check the secrets. The dependent DEV1 verification T031 is still `[ ]`. |

**Evidence gap**: no recorded evidence that the § 2 pre-deployment key check ran, that `DEV/ORACLE`,
`DEV/LDAP`, `DEV/JWT` exist, or that `OLD_TOKEN` was saved. Tagged `code` per the asymmetric rule
(work not demonstrable). If it was actually done, record the result (e.g. a note under the task or in
the PR) and re-classify as a record fix; otherwise demote to `[ ]`.

### 2. T005 — 🔍 PARTIAL (record)

**Task**: Implement `getSecret` in `HpcSecretsProxyImpl.java`: add `KEY_KEY = "key"`; refactor into one
private read-and-parse helper …; make both `getSystemAccountCredentials` overloads delegate with
`[USERNAME, PASSWORD]`.

| Layer | Result | Detail |
|---|---|---|
| 1 File existence | positive | `hpc-integration-impl/.../aws/secretsmanager/impl/HpcSecretsProxyImpl.java` |
| 2 Git diff | positive | modified |
| 3 Content | **negative** | `KEY_KEY` is defined nowhere (`grep -rn KEY_KEY --include=*.java src/hpc-server` → no match, `target/`/`bin/` excluded). The pre-existing `USERNAME_KEY`/`PASSWORD_KEY` constants were also removed. `getSecret` (line 214), `readSecret` (private helper, line 301), `parseSecret` (line 159), `CREDENTIALS_FIELDS` (line 63) present |
| 4 Dead code | positive | `getSecret` called by `HpcSecretsLoader.load()` (lines 102–104); `readSecret` called by `getSecret` and `getCredentials` (line 284); both `getSystemAccountCredentials` overloads → `getCredentials` → `readSecret(…, CREDENTIALS_FIELDS)` |
| 5 Semantic | (not run — mechanical negative) | Definition search for verdict classification: ⚠️ Interpretive — the JSON key names come from `HpcSecretField.value()` (XSD enum `username`/`password`/`key` in `HpcUser.xsd`), used in `parseSecret` lines 176 and 193. Validation implemented as described: exact field set, missing/empty/non-string named (`getRequiredValue`, line 343), extra keys counted not named with "has N unexpected key(s); only the keys … are allowed" (lines 184–187, `allowedKeysDescription`), values verbatim, only requested fields set, null/empty/null-element/duplicate field list → `INVALID_REQUEST_INPUT` before any store read (lines 216–227). The 2256 credential message text is unchanged ("only the keys username and password are allowed"). |

**Evidence gap**: task text names a constant `KEY_KEY = "key"` that does not exist; the implementation
uses `HpcSecretField.KEY.value()` instead. Behaviour is implemented and wired — fix the task text, not code.

## Verified Items

| Task | Verdict | Evidence |
|---|---|---|
| T001 | ✅ VERIFIED | `origin/releases/3.33.0` is an ancestor of HEAD; `HpcSecretsProxy.java` and `HpcSecretsProxyImpl.java` exist. ⚠️ Interpretive: the "before any change" `-DskipTests install` cannot be reproduced retroactively; the current full build is green |
| T002 | ✅ VERIFIED | `HpcUserTypes.xsd` line 35 `<xsd:enumeration value="JWT" />`; used by `HpcSecretsLoader` line 104 |
| T003 | ✅ VERIFIED | `HpcUser.xsd` `HpcSecretField` (username/password/key) and `HpcSystemSecret` (`integratedSystem` required, `username`/`password`/`key` `minOccurs="0"`); generated classes used in proxy, loader and tests; build compiles them |
| T004 | ✅ VERIFIED | `HpcSecretsProxy.getSecret(HpcIntegratedSystem, List<HpcSecretField>)` with full Javadoc |
| T006 | ✅ VERIFIED | `HpcSecretsProxyImplTest`: ORACLE 3 fields, JWT key only, LDAP+key rejected, JWT+username rejected, AWS/TRINO+key rejected, missing/empty/non-string key, extra field not echoed, invalid lists (null/empty/null element/duplicate) with `never().getSecretValue`; no pre-existing lines removed; 32/32 pass |
| T007 | ✅ VERIFIED | `hpc-dao-api/.../HpcOracleConnectionDAO.java` `connect(String, String, String) throws HpcException`; implemented by `HpcOracleConnectionDAOImpl`, injected in `HpcSecretsLoader` |
| T008 | ✅ VERIFIED | `HpcOracleDataSource extends BasicDataSource`; both `getConnection` overloads throw `SQLException("Oracle credentials have not been applied")` until package-private `applyCredentials`; `volatile` flag; wired as `hpcOracleDataSource` bean class (also adds `revokeCredentials`, used on test-connection failure) |
| T009 | ✅ VERIFIED | `HpcEncryptor`: public no-arg ctor, package-private `setKey` (same `Cipher.getInstance("AES")` / `SecretKeySpec(key.getBytes(),"AES")`), `volatile` ciphers, `assertKeyApplied()` → `IllegalStateException("Oracle encryption key has not been applied")` before the existing try in `encrypt`/`decrypt`; `setKey` called by `HpcOracleConnectionDAOImpl` line 88 |
| T010 | ✅ VERIFIED | `HpcOracleConnectionDAOImpl`: `@Autowired @Qualifier` data source and encryptor, `synchronized connect`, empty args → `INVALID_REQUEST_INPUT` before the one-time attempt is consumed; after non-empty args validate, second call → `UNEXPECTED_ERROR`, `setKey` → direct driver `getConnection`/`isValid(30)`/close → `applyCredentials` only after validation, connection failure → `DATABASE_ERROR`/`ORACLE` fixed message without driver text and key cleared; empty-argument retry and failed-attempt rejection covered by tests; bean `hpcOracleConnectionDAO` in dao XML |
| T011 | ✅ VERIFIED | `dbConnect()` removed from `HpcDataManagementConfigurationDAOImpl`; no `dbConnect` reference left in `*.java`/`*.xml`; no unused imports left |
| T012 | ✅ VERIFIED | dao beans XML: `hpcOracleDataSource` → `HpcOracleDataSource` without username/password (driverClassName, url, maxTotal, destroy-method kept); `hpcOracleEncryptor` without `constructor-arg`; `hpcDataManagementConfigurationDAO` without `init-method`; `hpcOracleConnectionDAO` bean added |
| T013 | ✅ VERIFIED | `HpcLdapAuthenticationProxy.setServiceAccountCredentials(String, String) throws HpcException` with Javadoc; called by `HpcSecretsLoader` line 107 |
| T014 | ✅ VERIFIED | Ctor 10 → 8 args, no `SECURITY_PRINCIPAL/CREDENTIALS` in ctor; `setServiceAccountCredentials` validates and puts both into `environment`, no bind; `assertServiceAccountCredentialsApplied()` in `getUserFirstLastName`, `getNihSac`, `getDistinguishedName` (and `getFullyDistinguishedName`, so `authenticate` also fails closed — consistent with research D6); `authenticate` body unchanged |
| T015 | ✅ VERIFIED | integration XML: LDAP username/password args removed, remaining 8 re-indexed 0–7 |
| T016 | ✅ VERIFIED | `HpcSecretsLoader`: reads ORACLE [U,P,K], LDAP [U,P], JWT [K] before applying; `connect` → `setServiceAccountCredentials` → JWT key; second `load` → `UNEXPECTED_ERROR`; info log without values; package-private `getJwtSigningKey()`; no reload method; bean `hpcSecretsLoader` `init-method="load"` |
| T017 | ✅ VERIFIED | `HpcSecurityServiceImpl`: `@Value(...authenticationTokenSignatureKey)` field removed; `@Autowired HpcSecretsLoader secretsLoader`; `signWith(HS256, secretsLoader.getJwtSigningKey())` (line 597) and `setSigningKey(secretsLoader.getJwtSigningKey())` (line 609) |
| T018 | ✅ VERIFIED | app-service XML: `hpcSecretsLoader` declared first; `depends-on="hpcSecretsLoader"` on `hpcSystemAccountLocator`, `hpcDataManagementConfigurationLocator`, `hpcQueryConfigurationLocator`. Other init-methods (`hpcMetadataDAO.init`, `hpcLastAccessDAO.init`, `HpcDataMigrationServiceImpl.init`) checked: no DB reads |
| T019 | ✅ VERIFIED | `hpcScheduledTasks` has `depends-on="hpcSecretsLoader"`; scheduler WAR imports `classpath*:/META-INF/spring/*-beans-configuration.xml` so the bean exists |
| T020 | ✅ VERIFIED | `hpcMigrationScheduledTasks` has `depends-on="hpcSecretsLoader"`; same import |
| T021 | ✅ VERIFIED | 6 properties removed from all 3 properties files; non-secret Oracle/LDAP settings kept; `hpc.service.systemAccount.aws.region` → `hpc.integration.secrets.region` in the 3 files and in the `hpcSecretsProxy` bean; leftover grep empty |
| T022 | ✅ VERIFIED | `hpc-ws-rs-test-mock.xml`: `hpcOracleEncryptor` without arg; LDAP proxy 8 args (0–7, stray `N/A}` fixed); also adds a Mockito `hpcSecretsLoader`. Static check only (`hpc-ws-rs-test` tests skipped in build) |
| T023 | ✅ VERIFIED | `HpcOracleConnectionDAOImplTest.testConnect` (`InOrder` key → credentials → getConnection → isValid → close), `testConnectEmptyArguments`; pass |
| T024 | ✅ VERIFIED | `HpcEncryptorTest.testRoundTrip`, `testKeyNotApplied`; pass |
| T025 | ✅ VERIFIED | `HpcSecretsLoaderTest.testLoad` (exact field lists, verbatim values, JWT key); pass |
| T026 | ✅ VERIFIED | `HpcSecurityServiceImplTest`: created token validates, pre-change jjwt `signWith(HS256, String)` token validates, other key rejected; pass |
| T027 | ✅ VERIFIED | `HpcSystemAccountLocatorTest.testReloadDoesNotReadStartupSecrets` (never `getSecret`/`getSystemAccountCredentials` for ORACLE/LDAP/JWT); pass |
| T028 | ✅ VERIFIED | `HpcLdapAuthenticationProxyImplTest`: empty username/password → `INVALID_REQUEST_INPUT` naming argument, value absent; lookups before set → `UNEXPECTED_ERROR` without contacting LDAP; pass |
| T029 | ✅ VERIFIED | `HpcEncryptorTest.testKeyEquivalenceWithPreChangeCipher` (both directions + identical ciphertext); pass |
| T032 | ✅ VERIFIED | `HpcOracleConnectionDAOImplTest.testConnectInvalidKey`, `testConnectFailure` (no ORA text/username/password, no cause), `testConnectInvalidConnection`, `testConnectCalledTwice`; pass |
| T033 | ✅ VERIFIED | `HpcOracleDataSourceTest`: both `getConnection` overloads throw before `applyCredentials` without reaching the driver; after, delegates to the pool/driver; pass |
| T034 | ✅ VERIFIED | `HpcSecretsLoaderTest.testJwtReadFailure`, `testLdapReadFailure`, `testOracleConnectFailure`, `testLoadCalledTwice`, `assertNoSecretValue`; pass |
| T036 | ✅ VERIFIED | `src/hpc-server/.github/copilot-instructions.md`: Secrets paragraph (`key` field, `getSecret`, `HpcSecretsLoader`), Spring startup-ordering bullet (`depends-on="hpcSecretsLoader"`), Oracle bullet (`<prefix>/ORACLE`, `HpcOracleConnectionDAO`, fail-closed) |
| T038 | ✅ VERIFIED (by execution) | `mvn -B clean install` exit 0 / BUILD SUCCESS this run; quickstart § 1 leftover `git grep` printed nothing |

## Unassessable Items

| Task | Verdict | Reason |
|---|---|---|
| — | — | None |

## Observations (non-verdict)

- `HpcLdapAuthenticationProxy.java` and `HpcLdapAuthenticationProxyImpl.java` were converted from CRLF
  to LF line endings, so `git diff` shows whole-file rewrites (145 and 791 lines; 11 and 43 lines with
  `--ignore-cr-at-eol -w`). The repo instructions say to preserve each file's existing formatting.
  This does not affect any verdict.

## Machine-parseable Verdicts

| Task | Verdict | Summary |
|---|---|---|
| T001 | ✅ VERIFIED | Branch based on releases/3.33.0; 2256 secrets proxy files present |
| T002 | ✅ VERIFIED | JWT added to HpcIntegratedSystem XSD |
| T003 | ✅ VERIFIED | HpcSecretField enum and HpcSystemSecret type in HpcUser.xsd |
| T004 | ✅ VERIFIED | getSecret declared in HpcSecretsProxy |
| T005 | 🔍 PARTIAL (record) | KEY_KEY constant does not exist; HpcSecretField.value() used instead; behavior implemented |
| T006 | ✅ VERIFIED | HpcSecretsProxyImplTest extended; 32/32 pass |
| T007 | ✅ VERIFIED | HpcOracleConnectionDAO interface created and wired |
| T008 | ✅ VERIFIED | HpcOracleDataSource fail-closed pool, bean class in dao XML |
| T009 | ✅ VERIFIED | HpcEncryptor no-arg ctor, setKey, volatile ciphers, IllegalStateException guard |
| T010 | ✅ VERIFIED | HpcOracleConnectionDAOImpl connect implemented and wired |
| T011 | ✅ VERIFIED | dbConnect removed |
| T012 | ✅ VERIFIED | dao beans XML updated per contract |
| T013 | ✅ VERIFIED | setServiceAccountCredentials on LDAP proxy interface |
| T014 | ✅ VERIFIED | LDAP proxy 8-arg ctor, credentials setter, fail-closed lookups |
| T015 | ✅ VERIFIED | LDAP bean args removed and re-indexed |
| T016 | ✅ VERIFIED | HpcSecretsLoader reads all then applies; init-method bean |
| T017 | ✅ VERIFIED | HpcSecurityServiceImpl signs/parses with loader key |
| T018 | ✅ VERIFIED | hpcSecretsLoader first; depends-on on 3 locators |
| T019 | ✅ VERIFIED | hpcScheduledTasks depends-on hpcSecretsLoader |
| T020 | ✅ VERIFIED | hpcMigrationScheduledTasks depends-on hpcSecretsLoader |
| T021 | ✅ VERIFIED | 6 properties removed in 3 files; region property renamed |
| T022 | ✅ VERIFIED | ws-rs-test mock XML updated (static check) |
| T023 | ✅ VERIFIED | HpcOracleConnectionDAOImplTest success/empty-args cases pass |
| T024 | ✅ VERIFIED | HpcEncryptorTest round-trip and fail-closed pass |
| T025 | ✅ VERIFIED | HpcSecretsLoaderTest field lists and verbatim values pass |
| T026 | ✅ VERIFIED | HpcSecurityServiceImplTest 3 cases pass |
| T027 | ✅ VERIFIED | HpcSystemAccountLocatorTest regression case passes |
| T028 | ✅ VERIFIED | HpcLdapAuthenticationProxyImplTest passes |
| T029 | ✅ VERIFIED | HpcEncryptorTest key-equivalence case passes |
| T030 | 🔍 PARTIAL (code) | Operational DEV1 key check, secret provisioning and OLD_TOKEN capture: no evidence/record in tree |
| T032 | ✅ VERIFIED | HpcOracleConnectionDAOImplTest failure cases pass |
| T033 | ✅ VERIFIED | HpcOracleDataSourceTest passes |
| T034 | ✅ VERIFIED | HpcSecretsLoaderTest failure cases pass |
| T036 | ✅ VERIFIED | hpc-server copilot-instructions updated |
| T038 | ✅ VERIFIED (by execution) | mvn -B clean install green and leftover git grep empty this run |

## Walkthrough Log

- Walkthrough ended early by user command (`done`) at flagged item 1 of 35.
- Addressed in walkthrough: 0 of 35 flagged items.

## Walkthrough Log

| Task | Verdict | Disposition |
|------|---------|-------------|
| T030 | 🔍 PARTIAL (code) | Not addressed (walkthrough ended by user). User confirmed in session: DEV secrets created, key-hash check done, OLD_TOKEN accepted, local registration, JWT and LDAP login work. |
| T005 | 🔍 PARTIAL (record) → ✅ VERIFIED | Fix applied to the record after the walkthrough: T005 text, plan.md file table and research.md now say the JSON key names come from `HpcSecretField.value()` (no `KEY_KEY`). No code change. |

Note: during the walkthrough, CRLF line endings were restored in `HpcLdapAuthenticationProxy.java` and `HpcLdapAuthenticationProxyImpl.java` (whole-file diffs reduced to the real changes); `hpc-integration-api` and `hpc-integration-impl` recompiled.
