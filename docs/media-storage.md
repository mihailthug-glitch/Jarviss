# Jarviss media storage

New feed attachments are uploaded as raw binary to `POST /jarvis/media/upload`.
The API validates MIME type and file signatures, enforces a 30 MiB limit, writes
the file atomically outside the Git checkout, and stores ownership plus metadata
in PostgreSQL. Feed posts keep only the opaque media ID, MIME type, kind and size.

## Storage location

By default files are stored under:

`~/.local/share/kumar/jarviss-media`

Set `JARVISS_MEDIA_DIR` in the Kumar service environment to use a dedicated
persistent directory, for example:

`JARVISS_MEDIA_DIR=/home/ubuntu/kumar-data/media`

The service account must be able to create and write that directory. Back up
this directory together with PostgreSQL. A database-only backup does not contain
the binary media files.

## Compatibility

Existing posts containing the previous Base64 media JSON remain readable.
New uploads use the file API and database metadata. Existing Base64 records are
not automatically migrated or deleted by this change.

## Signed Android release

The signed release workflow expects these GitHub Actions repository secrets:

- `ANDROID_KEYSTORE_BASE64`: base64-encoded existing release keystore
- `ANDROID_KEYSTORE_PASSWORD`
- `ANDROID_KEY_ALIAS`
- `ANDROID_KEY_PASSWORD`

The keystore must be the same signing identity used for existing public installs,
otherwise Android will reject the APK as an update. After adding the secrets and
merging the workflow to `main`, run **Signed Jarviss APK release** from Actions.
The workflow publishes an asset named `Jarviss.apk` under a `build-signed-N`
release tag for the Kumar update watcher.
