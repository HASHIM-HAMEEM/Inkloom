# Long audio recordings: storage optimization

The app does not have a 70-minute recording ceiling from Supabase's per-file upload limit. My earlier warning confused the combined size of a lecture with the size of each uploaded object. The recorder already saves a new AAC/M4A segment every 30 seconds, and sync represents each segment as a separate encrypted asset. A three-hour lecture can exceed 50 MB in total without any individual object approaching that limit.

Supabase distinguishes a project-wide maximum upload size from optional bucket-level limits. The connected `assets` bucket is private and has no explicit bucket-level file-size restriction, so it inherits the project's global limit. This read-only check does not establish the current global setting or the account's total storage allowance. No storage limits, policies, user recordings or subscription settings were changed for this optimization. [1]

## New recording quality choice

The recording dialog now offers **Speech · smaller files** and **High quality**. Speech is the default for a new preference and requests AAC at 48 kbps, 24 kHz, mono. High quality requests AAC at 96 kbps, 44.1 kHz, mono. The selection is remembered on the device and held constant for the entire recording, including after pauses. Both keep the existing M4A format and playback workflow.

The bitrate-only estimates are 21.6 MB/hour for Speech and 43.2 MB/hour for High quality. A two-hour Speech lecture targets 43.2 MB of audio payload rather than 86.4 MB at the previous bitrate. A 30-second segment targets approximately 180 KB or 360 KB, respectively. File headers, encryption framing and device encoder behavior add overhead; these are estimates, not phone measurements or quality guarantees.

Existing recordings are not transcoded, replaced or deleted. They retain their original quality and file size. Compression of an old recording would require a separate, explicitly selected conversion workflow; it should preserve the original until the replacement has been verified.

## Sync fixes in this build

Local recordings store filenames such as `segment-0000.m4a`, whereas synced recordings reference internal asset paths. Sync previously treated local filenames as standalone file paths, skipped the real audio files and could publish a recording manifest referring to assets it had never uploaded. A shared resolver now handles both representations and rejects paths outside the app's recording and asset directories. Playback uses the same resolver.

Audio segments receive the existing deterministic recording-and-index asset IDs. This preserves compatibility with earlier manifests. Sync now queues new or unuploaded segment assets, rather than re-queuing already uploaded immutable segments on every run. Existing pending asset metadata remains pending until acknowledged. Valid local source files are reused during pull, avoiding a second download of the originating device's own recording.

An unuploaded asset must have a nonempty local file matching its recorded size and hash before an upload can proceed. A recording's manifest is not encoded for upload until its referenced segment objects have uploaded. Missing or changed files produce a recoverable sync error instead of being silently acknowledged as uploaded. Completed segment uploads keep their stored object keys, so later retries reuse them; an interruption between a successful object upload and saving its key can still repeat that small object upload.

Downloaded assets are checked against their recorded size and hash. A database row alone no longer proves that a cached file exists. Asset repair updates the existing row in place, avoiding replacement-related foreign-key cascades. A pulled recording with a missing asset reference fails before replacement instead of silently shortening its segment list. This preserves segment ordering, playback offsets and index-derived IDs. General editing or reordering of recording segments remains outside this change.

Each piece is far below Supabase's 6 MB recommendation threshold for standard uploads, so adding resumable-upload infrastructure is unnecessary for this recording format. Larger unrelated assets such as PDFs may still benefit from resumable uploads. [2]

## What this does not solve

Segmenting addresses the per-object limit; it does not increase the project's total storage allowance. Long recordings still consume space across all their objects. The lower bitrate reduces that consumption, but it does not make storage unlimited.

Garbage collection for deleted recordings should be a separate owner-scoped workflow that first checks live recording references. This build does not delete cloud objects automatically. Already published manifests whose original audio never reached storage cannot reconstruct that audio from metadata; the originating device must still have the original segments to upload them.

The existing recorder finalizes and restarts MediaRecorder between segments. This update does not claim to eliminate small recording-boundary gaps. Long physical-device tests remain necessary for microphone capture, pause/resume, screen-off operation, playback across segment boundaries and end-to-end sync between two signed-in devices. The host tests simulate manifests and files; they do not record a real three-hour lecture.

## References

[1]: https://supabase.com/docs/guides/storage/uploads/file-limits "Supabase global and bucket-level upload limits"
[2]: https://supabase.com/docs/guides/storage/uploads/standard-uploads "Supabase standard uploads and the 6 MB recommendation"
