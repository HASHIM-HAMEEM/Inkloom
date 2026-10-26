# v50 — deletion convergence and account-safe recovery

This continuation fixes the two sync defects reproduced against main `34c80f8d208140eb16470a8f4479fcf60e03a0e2`. It preserves native app features, package identities and the original signing configuration. No production backend migration is deployed by this change.

## Durable outgoing ink deletion

Deleting a page now retains each acknowledged stroke's identity, layer, revision and bytes in the device-local `stroke_delete_tombstones` journal. The outbox publishes encrypted, versioned tombstones through the existing ownership/CAS RPC rather than dropping the identity before synchronization. Failure or a stale cloud conflict leaves the tombstone available for retry. Final fingerprint/conflict recheck, eligible-tombstone removal and outbox acknowledgement share one SQLite write transaction; a newer local mutation cannot be cleared by an older successful network response.

Page-keyed multi-layer conflicts retain candidate identity. Keeping local content uses the reviewed remote version only for the reviewed stroke and the individually known server version for other layers. Using the cloud candidate discards only its corresponding local deletion, preserves unrelated pending layers/deletes, and never republishes the accepted live candidate's old deletion. Additional retained candidate conflicts remain reviewable. An empty derived recognition queue is removed only after its parent page deletion is acknowledged, not when a parent conflict remains.

The local database advances from version 21 to 22. The new journal includes a durable `quarantined` bit. Tombstones of ambiguous ownership remain preserved locally but are not transmitted after an account transition, even if a later edit re-queues the same page.

## Recovery and protected ownership

Explicit cloud recovery captures one owner/token fence before reading the encryption key. It validates account generation/key identity before the request, after the response/decryption, and at the local history-write boundary. Responses are validated before any history row is committed. A blocked response belonging to an older account or key cannot insert partial or stale history; unchanged sessions still recover successfully.

Protected session/key writes and legacy migrations use managed write ownership. Fenced local publication uses short read ownership; no network request is made while holding the ownership lock. Key reads do not attempt read-to-write upgrades. Reload reads the protected session after acquiring write ownership, avoiding stale visible-session replacement.

Account transitions first commit SQLite quarantine/queue rebuilding, then remove the old protected key, and only then update the completed-owner UID marker. Startup compares authenticated and completed owners and replays unfinished transitions before migration/scheduling. A failed secret cleanup preserves a replayable marker and rejects the old key rather than silently running under a new account. These safeguards are exercised by deterministic interrupted-transition/restart fixtures, not claimed as physical-device crash-injection proof.

## Native accessibility and CI

The native ink surface now routes a confirmed finger click through `performClick()` without replacing its audio seek or object-edit interactions. Android instrumentation covers one click, no drag click, consumed image-edit drag, and an audio-linked tap that seeks once without creating ink. JNI-dependent tests run in the isolated Android QA app rather than being misrepresented as host execution. The process-wide sync manager retains only application context.

The existing GitHub validation workflow failed while requesting Google's removed legacy Android `tools` package. It now explicitly requests `platform-tools` from the pinned setup action. This corrects the observed installer request; a future GitHub run still needs its own actual result. The workflow remains validation-only, not an APK-signing or release workflow.

## Verification and distribution

See `v50-validation.json` and the accompanying verification report for executed counts, the exact source fingerprint and remaining release gates. The unchanged original external safety probes are rerun independently in addition to in-repository regressions. Synthetic QA data, fake transports and an isolated test package are used; no live notes or production backend records are read or modified.

A signed installable update must be produced by the user's existing private signing workflow and checked with `apksigner` against the appropriate original certificate and package. Never substitute the disposable QA key or a newly generated debug key, uninstall the installed app, clear notes, or distribute an unsigned inspection APK as a release. Cloud-enabled distribution also requires the existing Supabase URL and public/anon client key; never embed a service-role credential.

At implementation time, the sole visible repository workflow is `android-validation.yml`, which explicitly does not sign/distribute APKs. The existing private signing workflow's location remains to be supplied; repository-secret metadata enumeration is forbidden to the connector (HTTP 403). No new signer or replacement backend was created.
