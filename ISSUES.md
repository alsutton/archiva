# Archiva Codebase — Bug & Security Findings

Audit of HEAD `0b4bacf87` (2026-11-15). Method: targeted manual reads plus parallel
deep-audit passes over (1) REST access control, (2) path traversal/file handling,
(3) injection/XXE/XSS, (4) auth/session/core concurrency/proxy. Every finding below was
re-verified against source before filing. **All 28 findings filed as public GitHub issues**
on https://github.com/alsutton/archiva per maintainer instruction (2026-11-15).
(Round 1: #87-#103. Round 2, path-traversal audit: #104-#108 + evidence comment on #90.
Round 3, REST access-control audit: #109-#114.)

Severity: High / Medium / Low. Status: `confirmed` (verified in code this session) or
`verify` (code fact confirmed, exploitability depends on runtime: Jetty/CXF URL decoding,
Oak SQL2 grammar, or redback jar behavior).

## Re-verification pass (2026-12-05)

Independent second pass over all 28 filed issues against HEAD `0b4bacf87` (= current
`origin/main`; the 9 newer commits are dependency-only). Every code claim was re-derived
from source, mitigating controls were searched for, and redback 2.6.2 behavior was checked
against the official sources jar and decompiled bytecode. Verdicts:

- **VALID (24)**: #88, #89, #90, #91, #92, #93, #94, #95, #96, #97, #99, #101, #102,
  #103, #105, #106, #107, #108, #109, #110, #111, #112, #113, #114. Minor accuracy
  corrections are noted inline as **[RV]**; sections without an [RV] note (#105, #109,
  #113) were re-verified clean.
- **PARTIALLY VALID (3)**: #98 (the ".lock files never deleted" claim is wrong), #100
  (code asymmetry real, exploitability not demonstrated — hardening/Low), #104 (code smell
  real, claimed impacts neutralized — hardening/Low).
- **INVALID (1)**: #87 — CSRF/origin protection **does** exist: redback's
  `RequestValidationInterceptor`, enabled by default, is wired into both JAX-RS servers.
  See section 3. Recommend closing the issue as invalid.
- Dependabot PR #118 (`http-proxy-middleware` 2.0.11 → 2.0.12) separately checked: valid —
  the lockfile genuinely pins 2.0.11 (transitive via webpack-dev-server) and 2.0.12 carries
  the upstream "harden ws upgrade()" security fix.

## Index

| # | GitHub | Severity | Status | Verdict | Area | Title |
|---|--------|----------|--------|---------|------|-------|
| 1 | [#89](https://github.com/alsutton/archiva/issues/89) | High | verify | valid | JCR metadata | JCR-SQL2 injection via unvalidated `{key}` path parameter (public endpoints) |
| 2 | [#90](https://github.com/alsutton/archiva/issues/90) | High | verify | valid (citation fixes) | JCR/file metadata | Unvalidated GAV/facet-name components in metadata store node paths |
| 3 | [#87](https://github.com/alsutton/archiva/issues/87) | High | confirmed | **INVALID** | REST/web | No CSRF/origin protection on `/restServices/*`, `/api/*` |
| 4 | [#96](https://github.com/alsutton/archiva/issues/96) | High | confirmed | valid (severity arguable) | filelock | File locking is a silent no-op by default (`skipLocking=true`, timeout 0) |
| 5 | [#91](https://github.com/alsutton/archiva/issues/91) | Med-High | verify | valid | Web/DAV | Uploaded artifacts served same-origin; no `nosniff`/CSP/`X-Frame-Options` → stored XSS |
| 6 | [#88](https://github.com/alsutton/archiva/issues/88) | Medium | confirmed | valid (scope narrower) | JCR metadata | `PROJECT_VERSION_VERSION_PROPERTIES` unsorted but used with `binarySearch` |
| 7 | [#92](https://github.com/alsutton/archiva/issues/92) | Medium | verify | valid | Web | `RestDocsServlet` serves arbitrary classpath resources unauthenticated; NPE |
| 8 | [#93](https://github.com/alsutton/archiva/issues/93) | Medium | confirmed | valid | Config | Remote repository / proxy passwords stored cleartext in `archiva.xml` |
| 9 | [#95](https://github.com/alsutton/archiva/issues/95) | Medium | confirmed | valid (corrections) | Auth | Locked admin accounts auto-unlocked on every restart |
| 10 | [#97](https://github.com/alsutton/archiva/issues/97) | Medium | confirmed | valid (mechanism fix) | filelock | Busy-spin with no backoff; default timeout 0 = wait forever |
| 11 | [#99](https://github.com/alsutton/archiva/issues/99) | Medium | confirmed | valid (direction fix) | Proxy | Promotion via `synchronized(path.intern())`; checksum/artifact move interleaving window |
| 12 | [#100](https://github.com/alsutton/archiva/issues/100) | Medium | verify | **partial** → Low | Proxy | `remotePath` used unnormalized in upstream URL — cache-key divergence |
| 13 | [#101](https://github.com/alsutton/archiva/issues/101) | Low-Med | confirmed | valid | RSS | Feed servlet scopes repos by unverified Basic-header username |
| 14 | [#102](https://github.com/alsutton/archiva/issues/102) | Medium | confirmed | valid | Auth | `ArchivaUserManagerAuthenticator` swallows init failure → login NPE |
| 15 | [#98](https://github.com/alsutton/archiva/issues/98) | Low | confirmed | **partial** | filelock | FD leak on `openLock` failure; release-ordering race; `.lock` residue |
| 16 | [#94](https://github.com/alsutton/archiva/issues/94) | Low | confirmed | valid (informational) | JCR metadata | Hardcoded `admin`/`admin` credentials in `JcrMetadataRepository.login()` |
| 17 | [#103](https://github.com/alsutton/archiva/issues/103) | Low | confirmed | valid | REST | `e.printStackTrace()` + raw exception messages reflected in REST responses |
| 18 | [#105](https://github.com/alsutton/archiva/issues/105) | Medium | confirmed | valid | Web/DAV | Dead hidden-path check → `.archiva`/`.indexer` internals readable **and writable** via `/repository/*` |
| 19 | [#104](https://github.com/alsutton/archiva/issues/104) | Medium | verify | **partial** → Low | REST | `DefaultCommonServices.loadResource` concatenates user locale into classpath resource name |
| 20 | [#106](https://github.com/alsutton/archiva/issues/106) | Low | confirmed | valid (hardening) | storage-fs | Containment lexical-only: symlinks followed read/write; `updateLocation()` unnormalized |
| 21 | [#107](https://github.com/alsutton/archiva/issues/107) | Low | confirmed | valid | REST | `fileLocationExists` probes arbitrary filesystem paths (admin-gated) |
| 22 | [#108](https://github.com/alsutton/archiva/issues/108) | Low | confirmed | valid (gate note) | merge | `Maven2RepositoryMerger` builds paths with raw `Paths.get()`, no containment |
| 23 | [#109](https://github.com/alsutton/archiva/issues/109) | **High** | confirmed | valid | REST search | **Anonymous cross-repo artifact metadata disclosure** — `redirectToArtifactFile` skips the observable-repo restriction |
| 24 | [#110](https://github.com/alsutton/archiva/issues/110) | Medium | confirmed | valid (outcome nuance) | REST v2 | v2 server wires undefined bean `bearerAuthInterceptor#rest` — v2 API cannot initialize |
| 25 | [#111](https://github.com/alsutton/archiva/issues/111) | Low-Med | confirmed | valid (remediation fix) | Secrets | LDAP bind password returned cleartext by v1+v2 config endpoints; model `toString` prints it |
| 26 | [#112](https://github.com/alsutton/archiva/issues/112) | Low | verify | valid (hedged) | REST v2 | `getManagedRepositories` lists ALL repos regardless of per-repo listing grants |
| 27 | [#113](https://github.com/alsutton/archiva/issues/113) | Low | confirmed | valid | REST | `getRunningRemoteDownloadIds` leaks repo ids to any authenticated user |
| 28 | [#114](https://github.com/alsutton/archiva/issues/114) | Low | confirmed | valid (understated) | Web | `JavascriptLogger` anonymous log-injection endpoints (log forging) |

---

## 1. JCR-SQL2 injection via `{key}` — #89 (High, verify)

**Sink** `metadata-store-jcr/.../jcr/JcrMetadataRepository.java`
- 114–124: query templates end in `WHERE ([facet].[` — caller appends the raw key.
- 897 / 909 / 921: `getArtifactsByProjectVersionFacet` / `getArtifactsByAttribute` /
  `getArtifactsByProjectVersionAttribute` — `StringBuilder(...).append(key)` (values bound
  as `$value`, key is not).
- 1481–1507 `searchArtifacts`: `theKey = "[" + key + "]"` spliced into `facetCondition`;
  the facet query `q2` (1500–1507) executes **unconditionally** — whitelist `binarySearch`
  at 1489 gates only `q1`.
- Echo paths: raw query logged at INFO (836, ~886); `runNativeJcrQuery` wraps Oak parse
  errors into `MetadataRepositoryException(e.getMessage())` (query reflected);
  `DefaultBrowseService` rethrows as `ArchivaRestServiceException(e.getMessage())`.

**Source** `archiva-rest-api/.../BrowseService.java` 260/279/298/338:
`artifactsByProjectVersionMetadata/{key}/{value}`, `artifactsByMetadata/{key}/{value}`,
`artifactsByProperty/{key}/{value}`, `searchArtifacts/{key}/{text}` — all
`@RedbackAuthorization(noPermission = true, noRestriction = true)` (guest-reachable);
impls (`DefaultBrowseService` 1013/1046/1079/1151) pass `key` through untouched. Exposed
under `/restServices/archivaServices/browseService/...`.

**Example** `.../artifactsByMetadata/name%5D%20%3D%20%24value)%20OR%20(1%3D1/x` → Oak parse
error reflects tampered `WHERE ([facet].[name] = $value) OR (1=1] ...` back to caller.

**Fix**: whitelist `^[A-Za-z][A-Za-z0-9.\-]*$` on `key` at REST boundary **and** in
JcrMetadataRepository (incl. q2 path); stop logging raw queries at INFO; generic error text.

**[RV 2026-12-05: VALID]** Re-verified verbatim — every cited line confirmed (templates
:114-123, splices :897/:909/:921, unconditional q2 at :1501-1509, anonymous
`@RedbackAuthorization` sources at `BrowseService:260/279/298/338`, INFO query logging at
:836/:886, message reflection via `MetadataRepositoryException` →
`ArchivaRestServiceException`). Full WHERE-clause escape past the `ISDESCENDANTNODE`
scoping still needs Oak grammar verification, but OR-injection within the WHERE clause is
clearly possible (the trailing `] = $value)` template can be absorbed by a crafted key).
High stands.

## 2. Unvalidated GAV/facet-name components in metadata store paths — #90 (High, verify)

Fix `82aa7b727` added `checkedRepositoryId()` (regex-whitelists repositoryId,
JcrMetadataRepository 1614–1620) but sibling components of the same paths are unchecked:
- `JcrMetadataRepository` 1636–1656, 1707–1709: `getFacetPath(repoId, facetId, name)`
  concatenates `name` verbatim; `getNamespacePath/getProjectPath/getProjectVersionPath/
  getArtifactPath` concatenate namespace/projectId/projectVersion/id verbatim
  (`namespace.replace('.', '/')` keeps `/` and `..` intact). Consumers: 423, 674, 987,
  1050, 1179, 1299, 1309, 1356, 1386, 1408, 1487.
- **Destructive variant**: `removeMetadataFacet` (702–715) resolves the name-built path then
  deletes cascading **up through empty parents**.
- `metadata-store-file/.../FileMetadataRepository.java` 137, 155, 268, 287, 640, 675, 752,
  792: `getDirectory(repoId).resolve(namespace + "/" + projectId + "/" + version)` — Java
  `Path.resolve` honors `..`/`/`; both providers are in the shipped WAR
  (`archiva-webapp/BUILD.bazel` 28–29).
- Taint: `BrowseService` `@PathParam` GAV → `DefaultBrowseService.getVersionsList/
  getProjectMetadata` → resolver → the above. No GAV syntax validation on read paths.

**Attack (file provider: CONFIRMED end-to-end; JCR provider: Oak may reject `..`/`/`
segments — verify live)**: CXF decodes `%2f`/`%2e` inside path segments, and
`archiva-jetty/bin/archiva:17` — the bundled runner script — starts with
`-Darchiva.repositorySessionFactory.id=file` (default `jcr` in archiva-runtime.properties:20).
Write primitive: `PUT .../browseService/metadata/%2e%2e%2f...%2fhome%2farchiva%2f.pwned/1.0/1.0/k/v`
→ `addMetadata:616` → `updateProjectVersion` → `Files.createDirectories` + properties write
(FileMetadataRepository 1207-1215). Read/enumeration: 858, 517/1033, 371 (readProperties =
`Files.newInputStream`, 847), getChildNamespaces/getProjects 1109-1180 list arbitrary
reachable dirs. **Recursive delete primitives**: removeProject 1189-1190,
removeProjectVersion 1200-1201, removeNamespace 621-625, removeArtifact 672-695,
removeMetadataFacet 435-436 → `FileUtils.deleteDirectory` on attacker-built paths.
(Filed as comment: https://github.com/alsutton/archiva/issues/90#issuecomment-6897457718)
**Fix**: one shared resolve-and-contain helper (normalize + startsWith + reject `..`/empty
segments, `toRealPath` after resolution) applied in FileMetadataRepository and the JCR path
builders — same discipline commit `82aa7b727` applied to repository ids.

**[RV 2026-12-05: VALID — two citation corrections]** (a) "getProjectVersionReferences
(1487)" is wrong: line 1487 is inside `searchArtifacts` and uses the *checked*
`getRepositoryContentPath` — not an unvalidated sink. (b) The `addMetadata` write primitive
requires `archiva-add-metadata` permission (not anonymous); the anonymous surface is the
read/enumerate side — the issue already hedged both. Shipped-distro `file` provider flag
(`archiva-jetty/bin/archiva:17`) re-confirmed; destructive `removeMetadataFacet`
cascade-delete and all cited `FileMetadataRepository` resolve() lines verified. High
stands.

## 3. No CSRF/origin protection — #87 (❌ INVALID on re-verification 2026-12-05)

**[RV 2026-12-05: VERDICT INVALID — the protection exists and is enabled by default.]**
The original audit grepped repo source only and missed the dependency-jar implementation:
`RequestValidationInterceptor` ships in `redback-rest-services-2.6.2.jar`
(`org.apache.archiva.redback.rest.services.interceptors`; confirmed against the official
Maven sources jar) as a `@Provider` `ContainerRequestFilter` registered
`@Service("requestValidationInterceptor#rest")`, and it is wired into **both** JAX-RS
servers in `archiva-rest-services/.../META-INF/spring-context.xml:74`
(`jaxrs:server "archivaServices"` → `/restServices/*`) and `:111` (`"v2.archiva"` →
`/api/v2/archiva`). Source defaults: `enabled = true`, `checkToken = true`,
`denyAbsentHeaders = true`. It matches `Origin`/`Referer` against the target URL (built
from `Host`/`X-Forwarded-*` or `rest.baseUrl`) and aborts 403 on mismatch ("HTTP Header
check failed. Assuming CSRF attack.") or absent headers ("Request denied. No Origin or
Referer header found…"). No shipped config disables it — only *test* resources set
`rest.csrffilter.enabled=false` — and the repo's own i18n help text documents "Default:
true" while `release-notes.md:186` lists `rest.csrffilter.*` as supported configuration.
The audit's jar-listing claim was also wrong: `HttpBasicAuthentication(Filter)` lives in
`redback-common-integrations-2.6.2.jar`, not the jar checked, and
`redback-integrations-security-2.6.2.jar` contains only `RedbackRoleConstants`.

**Recommendation**: close #87 as invalid. Residual hardening worth a *new*, narrower
issue: no `SameSite` cookie attributes anywhere; `rest.csrffilter.*` is admin-configurable
via REST; non-JAX-RS servlets (`/repository/*` WebDAV, `/feeds/*`, `/rest-docs/*`) sit
outside the interceptor.

<details><summary>Original (incorrect) analysis, kept for the record</summary>

`WEB-INF/web.xml`: only `CharacterEncodingFilter` on `/restServices/*`; `/api/*`
unfiltered; zero `<security-constraint>`/`<login-config>`. No CSRF filter exists anywhere:
`rest.csrffilter.*` strings live only in `i18n/default.properties` help text; the wired
redback 2.6.2 jars ship only authentication/authorization filters (verified from jar
listings). Cookie/cached-Basic login ⇒ cross-site admin actions. **Fix**: origin/referer
check with absent-origin deny on unsafe methods (or double-submit token).

</details>

## 4. File locking no-op by default — #96 (High, confirmed)

`FileLockConfiguration` (admin-api `.../beans/` 38/43 and configuration-model twin):
`skipLocking = true`, `lockingTimeout = 0`; `DefaultArchivaRuntimeConfigurationService`
89–90 pushes defaults; `DefaultFileLockManager` 128–132 returns dummy locks when skipped —
all `FilesystemStorage` `*Locked` helpers, proxy merge and WebDAV write paths run
unlocked. NPE: `Lock.isShared()` (Lock.java ~84) dereferences null `fileLock`.
**Fix**: lock by default, bounded timeout, null-safe `isShared()`.

**[RV 2026-12-05: VALID — severity arguable]** (a) No shipped config overrides the
defaults: `archiva-jetty/src/main/conf/archiva.xml` is an empty `<configuration/>`,
`default-archiva.xml` has no `fileLockConfiguration` section, and no Spring wiring sets
`skipLocking` — the bean's own field defaults (`DefaultFileLockManager:49,53`) apply.
(b) The `Lock.isShared()` NPE is dead code — zero callers repo-wide. (c) This matches
upstream Apache Archiva's shipped behavior, the feature is labeled experimental (i18n
"Skip Locking (currently experimental)"), and the `lockFiles` map is JVM-local anyway.
The default-off fact stands; High is arguable vs Medium.

## 5. Same-origin artifact serving / missing security headers — #91 (Med-High, verify)

`RepositoryServlet` on `/repository/*`, same origin as UI (web.xml 89–95, 122–125). Zero
hits repo-wide for `X-Content-Type-Options`, `Content-Security-Policy`, `X-Frame-Options`;
WebDAV layer never overrides content type. Deploy-rights user `PUT x/evil.html` →
same-origin stored XSS when admin browses it. **Fix**: nosniff + CSP + attachment/neutral
content-type for user content; separate origin ideal.

**[RV 2026-12-05: VALID]** The previously-unverified content-type behavior is confirmed:
`ArchivaDavResource:208` serves extension-derived MIME types and
`archiva-webdav/.../mime.types:111` maps `html htm → text/html`, so an uploaded
`evil.html` renders as HTML on the app origin. Zero security headers repo-wide (grep
matches only ISSUES.md); Jetty 9.4 adds none by default. Med-High reasonable for shared
instances.

## 6. Unsorted whitelist + `binarySearch` — #88 (Medium, confirmed)

`JcrConstants.java` 58–60: comment says "Must be alphabetically ordered!" but `"url"` sits
before `"scm.*"` (added MRM-1231 without resorting). `JcrMetadataRepository` 1489 uses
`Arrays.binarySearch` → undefined behavior; the q1 search branch fires nondeterministically.
**Fix**: sort array or use `Set.contains`.

**[RV 2026-12-05: VALID — scope narrower than filed]** Simulated `binarySearch` over the
exact array: only the three `scm.*` keys mis-search (return −10 → the q1 branch is silently
skipped); `"url"` itself is found correctly (it sits at the end of the sorted prefix).
Impact is under-searching only — no over-search, no security consequence. Low would be
fairer than Medium; the unsorted-array bug is real either way.

## 7. `RestDocsServlet` classpath disclosure — #92 (Medium, verify)

`archiva-web-common/.../docs/RestDocsServlet.java` 54–59: `pathInfo` → `getResourceAsStream`
with no allow-list; `/rest-docs/*` unmapped from any auth (web.xml 98–102, 117–120);
null stream → NPE 500; `.xsd` branch renders XML into HTML. **Fix**: prefix allow-list,
null check, explicit Content-Type.

**[RV 2026-12-05: VALID]** Both branches dereference the null stream (`.xsd` at :59, HTML
at :67) and neither sets a Content-Type (the issue mentioned only the .xsd branch).
Reachable resources are classpath-visible files (REST docs, packaged properties/yaml) —
mostly non-secret documentation, so Medium is the generous end of reasonable; the
unauthenticated arbitrary-classpath-read + guaranteed NPE are real.

## 8. Cleartext passwords in `archiva.xml` — #93 (Medium, confirmed)

`ConfigurationRegistryWriter.java` 250–253, 764–767 (and twins at 1053–1056 area):
`registry.setString(prefix + "password", value.getPassword())` for remote repos, managed
repo DB passwords, network proxies. No encryption facility in configuration-provider.
**Fix**: keystore-backed secret storage / secret-manager indirection; document perms.

**[RV 2026-12-05: VALID]** Re-confirmed verbatim (:250-253, :764-767) plus an additional
instance not in the issue: `writeLdapConfiguration` (:1053-1056) writes the LDAP `bindDn`
password the same way. "No encryption facility" re-confirmed — zero `encrypt|cipher|crypt`
matches across the configuration tree.

## 9. Admin auto-unlock on restart — #95 (Medium, confirmed)

`ArchivaLockedAdminEnvironmentCheck` ~126–137: `admin.setLocked(false); updateUser(admin)`.
Brute-force lockout for `admin` resets at every restart. **Fix**: unlock only via explicit
recovery operation; log/audit loudly.

**[RV 2026-12-05: VALID — two corrections]** There *is* a visible trace
(`log.info("Unlocking system administrator: {}", ...)` at :130), so "no visible audit"
overstates it (app log, not an audit event). Scope is every user assignment holding
SYSTEM_ADMINISTRATOR_ROLE, not only the default `admin` account. Startup wiring confirmed
(`SecuritySynchronization:162,192`). Medium stands.

## 10. Busy-spin / infinite wait in lock manager — #97 (Medium, confirmed)

`DefaultFileLockManager` 94–100 (read) and 188–193 (write): `continue` on map hit with no
backoff; timeout checked only `if (timeout > 0)` (82, 171) and default is 0 → unbounded
spin under contention; stale map entry pins thread forever. **Fix**: backoff/park,
unconditional bounded timeout.

**[RV 2026-12-05: VALID — one mechanism corrected]** A `close()` failure cannot leave a
stale map entry: `release()` removes the entry *before* `close()` (:262-263). A stuck
spinner requires a holder that never releases (caller bug/crash). The spin itself is
confirmed (no sleep/park anywhere in the class; timeout gated on `> 0` at :82/:171) and is
only reachable when an operator enables locking (`skipLocking=false`) — Medium is the high
end of reasonable.

## 11. Interned-string monitor + promotion window — #99 (Medium, confirmed)

`DefaultRepositoryProxyHandler` 608–616: `synchronized(resource.getPath().intern())`
(JVM-global string monitor); inside it checksum files move before the artifact via separate
`Files.move(REPLACE_EXISTING)` — readers can observe new artifact vs old checksum; per-JVM
only (useless for shared storage across instances; interacts badly with #4).
**Fix**: staging dir + atomic directory rename, or striped lock registry.

**[RV 2026-12-05: VALID — direction corrected]** Checksums move *first* (:610-612), the
artifact second (:613), so readers can observe a **new checksum against the old artifact**
(verification failure / broken pairing), not the reverse. Aggravating facts confirmed:
`StorageUtil.moveAsset`'s filesystem shortcut (:273-279) ignores the `locked` parameter
entirely — no lock fallback during promotion — and the intern monitor is not canonically
keyed (`FilesystemAsset.getPath()` returns the raw path; `a/./b` vs `a/b` get different
monitors; second intern-site at `RepositoryModelResolver:393`). Medium stands.

## 12. Unnormalized `remotePath` in upstream URL — #100 (Medium, verify)

`DefaultRepositoryProxyHandler` 517–527: `url + "/" + remotePath` verbatim, while local
asset paths are `normalize()`d (`FilesystemStorage.getAssetPath`). Divergence upstream-vs-
cache-key possible if dot-segments/double-encodings reach this layer. **Fix**: canonicalize
+ re-encode before URL build and cache-key derivation.

**[RV 2026-12-05: PARTIALLY VALID — downgrade to Low/hardening]** The asymmetry is
confirmed (`url + remotePath` verbatim at :518-526 vs normalized local resolution at
`FilesystemStorage.getAssetPath:72-78`), but no attacker-controlled unnormalized path can
reach `transferFile`: all callers supply derived or container-normalized paths
(`fetchFromProxies` :160-162 derives from the local asset path; `fetchMetadataFromProxies`
:339-347 from coordinates; the WebDAV entry :757-768 uses the Jackrabbit locator over a
Jetty-normalized URI, `%2F`/encoded traversal rejected by default). The ACL
whitelist/blacklist (:530-547) evaluates the same raw string used to build the URL, so URL
and ACL stay consistent. Classic cache-poisoning impact is speculative — keep as
defense-in-depth canonicalization.

## 13. RSS servlet pre-auth Basic-header scoping — #101 (Low-Med, confirmed)

`RssFeedServlet` 270–295: Base64-decodes `Authorization: Basic` and calls
`getObservableRepos(userCredentials[0])` **before** authentication; per-repo check only
catches `AuthorizationException`/`UnauthorizedException`; user-enumeration oracle;
`getSession(true)` per repo for anonymous scrapers. Also 231–237: realm headers built from
raw URL-derived `repoId/groupId/artifactId` (realm corruption; CRLF blocked by Jetty).
ROME feed bodies are safe (`RssFeedGenerator` 86 `text/plain`, escaping verified).
**Fix**: derive scoping from authenticated principal only; lazy sessions; sanitize realms.

**[RV 2026-12-05: VALID]** No cross-user disclosure occurs today (the per-repo check at
:313-320 genuinely enforces auth) — defense-in-depth framing is accurate. Oracle mechanism
confirmed concretely: nonexistent username → `PrincipalNotFoundException`
(`DefaultUserRepositories:159-161`) → caught at :349 → 401 `USER_NOT_AUTHORIZED`; existing
username with wrong password → uncaught `HttpAuthenticationException` → 401
`COULD_NOT_AUTHENTICATE_USER`. `getSession(true)` per repo (:314) and URL-derived realm
headers (:231-237) confirmed.

## 14. Authenticator swallows init failure — #102 (Medium, confirmed)

`ArchivaUserManagerAuthenticator.initialize()` 88–94: `catch (RepositoryAdminException)` logs
only (throw commented out) → `valid=false`, `userManagers` unset → `authenticate()` NPEs at
the `for (UserManager ... : userManagers)` loop (line ~108) on every login. Also
`e.printStackTrace()` (217) and `log.debug("Authenticate: {}", source)` (112) — password in
debug logs depends on redback `PasswordBasedAuthenticationDataSource.toString()` (verify).
**Fix**: fail fast at startup; null guard; log username only.

**[RV 2026-12-05: VALID — both hedges resolved adversely]** Redback 2.6.2 jar checks:
`DefaultAuthenticationManager` has no `isValid()` gating (nothing fails closed), and
`PasswordBasedAuthenticationDataSource.toString()` **does** include the password — the
debug-log credential leak at :112 is real. Narrowing: the catch traps only
`RepositoryAdminException`; runtime `getBean` failures still abort startup via
`@PostConstruct`, so the broken-state window is narrower than "any init failure" but real.
Medium stands.

## 15. Lock manager FD leak / ordering / residue — #98 (Low, confirmed)

`DefaultFileLockManager` 104–137/194–227: `Lock` constructor opens the `FileChannel`
(`Lock.java` 59) before `openLock()`; on `IllegalStateException` (caught ~134, trace-logged)
or `FileLockException` (132) the channel is never closed → FD leak per failed attempt.
`release()` (260–273) removes map entry **before** `lock.close()` (window where the path
appears unlocked while held). Lock files never deleted. **Fix**: close channel on failure;
close before map removal; clean lock files.

**[RV 2026-12-05: PARTIALLY VALID]** Confirmed: channel opened in the `Lock` constructor
(`Lock.java:59`) before `openLock()`, never closed on either catch path (:134-137 ISE,
:130-133 IOException) → FD churn per spin iteration; `release()` removes the map entry
before `close()` (:262-263). **Incorrect: ".lock files never deleted" — no `.lock`
sidecar files exist anywhere; the lock is an OS lock on the asset file itself** (strike
that claim from the issue). Also overstated: a second writer cannot own the path in-JVM
(overlapping `lock()` throws `OverlappingFileLockException`, an `ISE` subclass → the :134
catch). Bonus defect missed by the issue: with `timeout > 0`, `Lock.openLock`'s `tryLock`
(:137-139) can return `null` with no null-check — a never-acquired lock is reported as
acquired. Low stands.

## 16. Hardcoded JCR `admin`/`admin` — #94 (Low, confirmed)

`JcrMetadataRepository.login()` 1888–1890: `repository.login(new SimpleCredentials("admin",
"admin"...))`. Embedded in-process Oak → low exposure today; not rotatable; critical if Oak
remote access is ever enabled. **Fix**: in-JVM admin session or per-startup generated cred.

**[RV 2026-12-05: VALID — effectively informational]** Embedded-only re-confirmed:
`OakRepositoryFactory:557` builds in-process Oak over `FileStore`/`MemoryNodeStore`; no
`oak-remote`/`JcrRemote`/`JackrabbitRepository` anywhere in the tree. Line refs off by one
(the `login()` call is :1888-1889). Fair as a rotatable-credentials landmine note.

## 17. `printStackTrace` + raw error reflection in REST — #103 (Low, confirmed)

Multiple `e.printStackTrace()` in `DefaultBrowseService` (session-factory catch blocks) →
stack traces to stdout. `ArchivaRestServiceException(e.getMessage())` pattern
(`DefaultReportRepositoriesService` 221–224 etc.) leaks JCR/Oak internals and paths to
clients. **Fix**: route to logger; generic client errors + correlation IDs.

**[RV 2026-12-05: VALID]** Full delivery chain confirmed:
`ArchivaRestServiceExceptionMapper:58-63` copies `e.getMessage()` into the reason phrase
and the `ArchivaRestError` body (:50-55). 12 `printStackTrace()` calls in
`DefaultBrowseService` alone (:124, 175, 255, 555, 654, 711, 813, 994, 1023, 1056, 1089,
1161 — one proceeds with a null session, guaranteeing a downstream NPE); 100+
`ArchivaRestServiceException(e.getMessage(), e)` sites; Oak `QueryParseException` text
(echoing query fragments) can ride through to clients. Low stands.

---

## 18. Dead hidden-path check → `.archiva`/`.indexer` exposed — #105 (Medium, confirmed)

`ArchivaDavResourceFactory.java` 905-909: `locator.getResourcePath().startsWith(".")`
(`ArchivaDavResource.HIDDEN_PATH_PREFIX` = ".", ArchivaDavResource.java:77) — but
`ArchivaDavResourceLocator`'s constructor (52-57) **always prepends `/`**, so the guard never
fires. Listing code hides dot-entries (`getMembers` line 400) — intent proven; direct
addressing bypasses it. `GET /repository/<repo>/.archiva/...` serves internal metadata store
trees, `.indexer`/`.index` group dirs (`BasicRepositoryGroup.java:71-72`); with deploy rights,
PUT/DELETE dot-paths poison/destroy internals. Contained inside repo root (storage guard
holds) — integrity/confidentiality of internals, not traversal. **Fix**: check the path
*relative to the repository id*, per segment.

## 19. Locale concatenated into classpath resource name — #104 (Medium, verify)

`DefaultCommonServices.loadResource` (~95-130): `resourceName + "_" + locale + ".properties"`
→ `classLoader.getResourceAsStream`, loaded entries echoed back as `key=value`. Classloader
dot-dot escape depends on URLClassPath normalization (needs verification); classpath
probing is certain. **Fix**: BCP-47 whitelist on locale before interpolation.

**[RV 2026-12-05: PARTIALLY VALID — downgrade to Low/hardening]** Code claim confirmed
(`DefaultCommonServices:103-105,127`) and anonymous reachability confirmed
(`noRestriction=true`; redback `AuthenticationInterceptor` does not abort on such paths).
But the claimed impacts are neutralized: the resource name always begins with the literal
segment `default_<locale>`, so `..` can never act as a traversal segment, and the only
resources reachable are the intended public i18n bundles — the endpoint's purpose. No
traversal, no disclosure beyond public strings. Bonus real defect: `getAllI18nResources`
caches into an unbounded `ConcurrentHashMap` keyed by the attacker-supplied lowercased
locale (:149/163) → minor memory-growth DoS worth folding into any fix.

## 20. Lexical-only containment / symlink following — #106 (Low, confirmed)

`FilesystemStorage.getAssetPath` (72-79) never `toRealPath()`s the resolved asset — symlinks
inside a repo root are followed for read AND write (`FilesystemAsset` plain open stream
methods). `updateLocation()` (309-318) re-assigns `basePath = ...toAbsolutePath()` without
the constructor's `normalize().toRealPath()` (60) — inconsistent anchor. **Fix**:
containment on resolved real path; normalize in `updateLocation`.

**[RV 2026-12-05: VALID as hardening]** Both claims confirmed: no `toRealPath()` on
resolved asset paths and no `NOFOLLOW_LINKS` on any stream/channel open
(`FilesystemAsset:317,324,336,343`); `updateLocation` (:309-318) skips the constructor's
`normalize().toRealPath()` (:60). Temper: exploitation first requires placing a symlink
inside a repo directory, and the `updateLocation` inconsistency only matters after an
admin-driven location change. Low is right.

## 21. `fileLocationExists` path oracle — #107 (Low, confirmed)

`ManagedRepositoriesService.java` 95-100 / `DefaultManagedRepositoriesService.java` 158-163:
`Files.exists(Paths.get(location))` on raw query param (`removeExpressions` only strips
`${...}` placeholders). `@RedbackAuthorization(OPERATION_MANAGE_CONFIGURATION)` — admin-only,
so a confined confused-deputy oracle. **Fix**: restrict to configured storage roots.

**[RV 2026-12-05: VALID]** Admin gate confirmed system-admin-only:
`OPERATION_MANAGE_CONFIGURATION` appears only in the permanent
`archiva-system-administrator` role (`redback.xml:144-152`); `removeExpressions`
(`DefaultRepositoryCommonValidator:165-173`) only substitutes `${appserver.*}`
placeholders. Cosmetic: malformed input can throw `InvalidPathException` → unhandled 500.
Low stands.

## 22. Merger raw `Paths.get` — #108 (Low, confirmed)

`Maven2RepositoryMerger` (~205-215, 240-245, 268, 289): `Paths.get(repoPath, artifactPath)` +
`Files.createDirectories`/copy with no validation; `artifactPath` interpolated from metadata
records. Contained today only because each element is a single name — the one metadata-record
filesystem consumer lacking the storage guard, so any metadata-poisoning bug (→ #90/#105)
converts into out-of-tree writes during admin merges. **Fix**: apply the shared
resolve-and-contain helper.

**[RV 2026-12-05: VALID as defense-in-depth]** All cited `Paths.get` sites confirmed
outside the storage-layer guard (:207/209, 240-245, 268, 289; writes at 371/392).
Containment-today holds because valid Maven coordinates contain no slashes/`..`
(`Maven2RepositoryPathTranslator.toPath:108-116`). Correction: the trigger gate is
`OPERATION_MERGE_REPOSITORY` (repository-manager lineage, `redback.xml:334-338`) —
repository admins, not only system admins, can trigger merges. Low stands.

## 23. Anonymous cross-repo metadata disclosure — #109 (High, confirmed)

`SearchService.java` 126-133: `/searchService/artifact` (`redirectToArtifactFile`) is
`noPermission=true, noRestriction=true` (anonymous). `DefaultSearchService.java` 389-391:
`searchField.setRepositories(isEmpty(repositoryId) ? userRepos : asList(repositoryId))` —
the caller's `r=` id bypasses `restrictToObservableRepos` (lines 282-290), which commit
`29c6d6594` applied to every *other* search method. No backstop: `MavenRepositorySearch.search`
(archiva-maven-indexer 106/147) never dereferences its `principal` argument.
`GET .../artifact?r=<private>&g=...&v=...` → hits + 307 URL for anonymous callers.
**Fix**: restrict as siblings do; make the indexer reject unfiltered repo lists.

## 24. Undefined `bearerAuthInterceptor#rest` bean — #110 (Medium, confirmed)

`archiva-rest-services/.../META-INF/spring-context.xml:109` refs a bean defined nowhere in
repo or any dependency jar (constant-pool scan) — v2.archiva server bean fails to start
(verify startup behavior at runtime). Not a bypass today (permissionInterceptor self-
authenticates; all v2 endpoints annotated — `copyArtifact` checks src-READ/dst-ADD in impl
L264-357; `deleteProject` is a `return null` stub). **Fix**: implement the bearer interceptor,
don't just drop the ref; add a context-load test to CI.

**[RV 2026-12-05: VALID — outcome nuance]** Byte-scan of all 291 dependency jars in the
Bazel maven cache: `bearerAuthInterceptor` occurs nowhere; the `#rest` naming mechanism is
real (redback classes carry `@Service("authenticationInterceptor#rest")` etc.). Nuance:
`default-lazy-init="true"` (`spring-context.xml:28`) means the likely runtime outcome is
the v2 server bean never instantiating (`/api/v2/archiva` dead/unmapped) rather than a
hard startup failure — the issue already hedged this. "Not an auth bypass today" holds at
bytecode level (`PermissionsInterceptor` self-authenticates; `copyArtifact` checks perms
in impl :264; `deleteProject` is a `return null` stub :376-378). Introduced by
`d5d9c6d6d`.

## 25. LDAP bind password in cleartext REST responses — #111 (Low-Med, confirmed)

v2 `LdapConfiguration.of` copies `setBindPassword(getPassword())` (model line 82); model
`toString` prints `bind_password='...'` (line ~318); exposed via
`DefaultSecurityConfigurationService.getLdapConfiguration` (411-429) and v1
`getRedbackRuntimeConfiguration`. Admin-gated; dangerous once combined with #87 CSRF or admin
UI XSS. (Admin-model `LdapConfiguration` has no toString override → existing log.debug calls
do NOT leak it — verified.) **Fix**: mask on read, "unchanged if blank" on write; drop from
toString.

**[RV 2026-12-05: VALID — one remediation detail wrong]** All code claims confirmed (v2
`LdapConfiguration.of:82`, `toString:318`; v1 admin-model `getPassword()` without
`@JsonIgnore`; MANAGE_CONFIGURATION gating; admin-model has no `toString` override so the
`log.debug` calls don't leak today). **Wrong: "as the v1 runtime config already does for
mail" — the v1 `RedbackRuntimeConfiguration` model has no mail-server config at all, and
no masking/"unchanged-if-blank" logic exists anywhere in the repo or the redback jars.**
Low-Medium stands.

## 26. v2 `getManagedRepositories` unfiltered — #112 (Low, verify)

Interface `v2/svc/maven/MavenManagedRepositoryService.java` 79-82: permission check has no
resource; impl 120-137 returns `repositoryRegistry.getManagedRepositories()` wholesale. If
redback `authorize(user, OPERATION_LIST_REPOSITORIES, null)` matches any repo-scoped grant
(jar semantics), a user listed on ONE repo enumerates ALL repo configs. **Fix**: filter to
caller-listable repos.

**[RV 2026-12-05: VALID as correctly hedged]** Code claims fully confirmed (annotation
without `resource` at :82; impl returns `getManagedRepositories()` wholesale :120-137).
The open question remains: `DefaultPermissionEvaluator`'s bytecode shows resource
`startsWith`/`indexOf` matching, but null-resource `authorize` semantics can't be
conclusively reconstructed without a decompiler. Keep "needs verification"; Low is fair.

## 27. `getRunningRemoteDownloadIds` id leak — #113 (Low, confirmed)

`RepositoriesService.java` ~192-196 (`noPermission=true`) + impl ~1246-1249: any
authenticated user sees all busy repo ids regardless of visibility. **Fix**: filter to
observable.

## 28. `JavascriptLogger` anonymous log forging — #114 (Low, confirmed)

`@Path("/javascriptLogger/")` trace/debug/error are `noRestriction=true` — anonymous
arbitrary text into server logs (forging, disk pressure, terminal-escape injection).
**Fix**: require login, length-cap, strip control chars.

**[RV 2026-12-05: VALID — understated by the issue]** The interface exposes **five**
anonymous levels (`trace/debug/info/warn/error`, `JavascriptLogger:34-71`), not three, and
`DefaultJavascriptLogger` honors the caller-supplied `loggerName`
(`LoggerFactory.getLogger(javascriptLog.getLoggerName())`) — an anonymous attacker can
write into any named logger category, not just the service's own. Wired into
`archivaUiServices` → `/restServices/*`. Low stands.

## Audited — no findings (documented for completeness)

- **XXE**: `XMLReader.initWithStream` fully hardened (disallow-doctype, external entities/DTDs
  off, refuse-to-resolve resolver) and is the sole production parser for untrusted XML
  (`maven-metadata.xml` proxied/WebDAV-PUT paths, MavenMetadataReader 93/109). jackson-xml
  2.12.2 DTD-off by default; XPP3 has no DTD support; `XmlUtil` builder never parses;
  ROME output-only. No dom4j/StAX/JAXB/SchemaFactory in main code.
- **SQL/CQL**: Cassandra store uses driver QueryBuilder with **sorted** whitelist and
  escaped literals (driver 4.x).
- **Deserialization**: no `ObjectInputStream`/`XMLDecoder` in main sources.
- **EL/SpEL/Groovy**: none; vendored expression-evaluator expands only config strings +
  system properties (never HTTP input).
- **Command exec**: no `Runtime.exec`/`ProcessBuilder` in main sources.
- **LDAP injection**: no LDAP filter building in this tree (delegated to redback jars —
  upstream review candidate).
- **JSP XSS**: the legacy JSP tree does not exist in this fork (0 `.jsp` files); legacy
  Backbone templates use escaping `tmpl` syntax; Angular `[innerHTML]` bindings are
  sanitized (no `bypassSecurityTrust*` in tree).
- **Auth fixes present** (HEAD `0b4bacf87`): deny-on-absent-result
  (`ArchivaServletAuthenticator` 58–72), locked/expired refused pre-password-check +
  `AccountLockedException`/`MustChangePasswordException` no longer swallowed
  (`ArchivaUserManagerAuthenticator` 122–135, 206–212), WebDAV session attached only when
  authenticated (`ArchivaDavSessionProvider` 60–72), per-host proxy credential binding,
  atomic `FileUtils.writeAtomically` (fsync + ATOMIC_MOVE + perm preservation), transaction
  commit/rollback chain, `FilesystemStorage` path guard (`normalize()` + `startsWith`).
- **Secrets hygiene**: no default credential seed files (users.xml/registries.xml) shipped;
  `jetty.xml` empty keystore password; proxy passwords in-memory only in
  `ArchivaProxyRegistry`; CI workflows clean.
- **WebDAV traversal (GET/PUT/DELETE/MKCOL/MOVE/COPY)**: all methods verified to route through
  `managedRepository.getAsset()` → `FilesystemStorage.getAssetPath` which throws on escape;
  `Destination:` header cross-repo moves stay inside the source repo root; `Text.unescape`
  decoding traversal still lands in the guard. Only gap found was the dead hidden-path check
  (#105). (Note: `Maven2RepositoryStorage.getFilePath` 709-711 deliberately keeps `..`
  segments — fine given the downstream guard, fragile if ever called directly.)
- **Uploads**: `DefaultFileUploadService` filename checks (164-172, 261-272) miss lone `..`
  and `\..\` forms but bytes only ever land in server-generated temp filenames; storage-layer
  guard contains the rest (500-noise only).

- **REST authorization framework (verified at bytecode level, redback-2.6.2)**:
  `AuthenticationInterceptor`/`PermissionsInterceptor` are **deny-by-default** — a JAX-RS method
  with no `@RedbackAuthorization` gets 403 — and the claim this fork "lacks annotations" is
  FALSE: every JAX-RS method in `archiva-rest-api` and web-common interfaces carries the
  annotation (HTTP-method-annotation count == annotation count per file). Resource templates
  resolve from `@PathParam` and `@QueryParam`. All four JAX-RS servers (archivaServices,
  v2/archiva, archivaUiServices, redbackServices) attach all three interceptors.
- **Impl-side scoping verified**: `DefaultBrowseService.getSelectedRepos` (1353-1375) /
  `observableRepositoriesFor` (1334-1351) throw FORBIDDEN on non-observable ids and every read
  method routes through them; `RepositoriesService` destructive ops call
  `isAuthorizedToDeleteArtifacts` per repo (1147-1162); `MergeRepositoriesService` target
  authorization (154-157); `ReportRepositoriesService` observable checks (87-94, 188);
  `RssFeedServlet` per-repo read permission (254-341); `FileUploadService`
  `OPERATION_FILE_UPLOAD` + repo-scoped save.

## Not audited / follow-ups

- redback 2.6.2 **jars**: remember-me token validation & timing, default `PasswordEncoder`
  strength, LDAP filter building, `PasswordBasedAuthenticationDataSource.toString()`, and
  `authorize(user, perm, null-resource)` semantics for #26 — needs a jar decompile pass.
- Live exploitability checks: Oak path-grammar rejection of `..` segments (#2 JCR side),
  Oak SQL2 grammar escape (#1), classloader URLClassPath normalization (#19, #7), WebDAV
  content-type of uploaded `.html` (#5), shipped default config overriding `skipLocking` (#4),
  Spring startup behavior with the dangling v2 interceptor bean (#24).
- scheduler modules; maven-indexer internals (beyond the `MavenRepositorySearch` principal
  observation in #23).

**[RV 2026-12-05] Follow-up status after re-verification**: "shipped default config
overriding `skipLocking`" — resolved, no override exists (see #96 note). "WebDAV
content-type of uploaded `.html`" — resolved, `text/html` is served (see #91 note).
"Spring startup behavior with the dangling v2 interceptor bean" — likely lazy-init leaves
the v2 server unmapped rather than failing startup (see #110 note). Still open: redback
null-resource `authorize` semantics (#112), Oak SQL2/path-grammar escape checks (#89/#90),
classloader URLClassPath normalization (#104), remember-me/password-encoder jar review,
scheduler modules, maven-indexer internals.
