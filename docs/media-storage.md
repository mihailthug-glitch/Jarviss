# Jarviss media storage

New feed attachments are uploaded as raw binary to `POST /jarvis/media/upload`.
The API validates MIME type and file signatures, enforces a 30 MiB per-file limit and 500 MiB per-account quota, writes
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

Existing posts containing the previous Base64 media JSON are migrated to files
at API startup when their MIME type and file signature are supported. Unsupported
legacy formats remain readable in their original form. New uploads use the file
API and database metadata.

## Signed Android release

The existing **Build APK** workflow automatically builds, verifies and publishes
the signed APK on pushes to `main`. It uses the repository's configured release
keystore secrets and publishes a `Jarviss.apk` asset under a `build-signed-N`
tag for the Kumar update watcher.
