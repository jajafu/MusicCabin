# MusicCabin Release Guide

This guide covers the Android release workflow for public FOSS builds and optional private GMS builds. Routine code changes do not require release actions.

## GitHub Actions workflow

The [`Build & Release MusicCabin`](../.github/workflows/build-debug.yml) workflow is started manually with `workflow_dispatch`, with independent checkboxes for `release_foss` and `release_gms`.

- **FOSS (`release_foss`)**: builds and lints the Foss Release APK, uploads it as an artifact, and publishes or updates the public GitHub Release when run from `main`.
- **GMS (`release_gms`)**: builds and lints the GMS Release APK (using optional `GMS_RELEASE_*` keystore secrets, or falling back to the existing `RELEASE_*` keystore secrets), injects the private updater endpoint and read-only token into `BuildConfig` at build time, and publishes `MusicCabin-v<version>-car-gms.apk` directly to the private release repository when run from `main`. No GMS APK is uploaded as a public Actions artifact, and no private repository URL is stored in source code.

The workflow reads the version from `app/build.gradle.kts` and expects the following GitHub Secrets:

### FOSS secrets

- `RELEASE_KEYSTORE_BASE64`
- `RELEASE_STORE_PASSWORD`
- `RELEASE_KEY_ALIAS`
- `RELEASE_KEY_PASSWORD`

### Private GMS secrets (required when `release_gms` is checked)

- `GMS_UPDATER_API_BASE` (GitHub API base URL of the private releases repository, `https://api.github.com/repos/<owner>/<repo>`)
- `GMS_UPDATER_TOKEN` (fine-grained PAT with `Contents: Read-only` scoped only to the private releases repository, embedded in the private GMS APK)
- `GMS_RELEASE_TOKEN` (fine-grained PAT with `Contents: Read and write` scoped only to the private releases repository, used by CI to publish releases)
- Optional separate GMS signing key overrides (if omitted, the workflow reuses the FOSS `RELEASE_*` keystore secrets above):
  - `GMS_RELEASE_KEYSTORE_BASE64`
  - `GMS_RELEASE_STORE_PASSWORD`
  - `GMS_RELEASE_KEY_ALIAS`
  - `GMS_RELEASE_KEY_PASSWORD`

Release keystores, passwords, and tokens must never be committed to the repository.

## Release notes

Before starting the workflow, add a complete `## <version>` section to `changelog.md`. Describe the actual user-visible features, fixes, configuration changes, and upgrade notes for that version. The workflow uses this section to generate the GitHub Release notes and fails if it is missing.

The release APK must keep the existing package ID and signing key for in-place updates. Call out package or signing changes explicitly in the upgrade notes.

## Manual validation

For local pre-release validation, run:

```bash
./gradlew :app:assembleFossRelease :app:lintFossRelease --console=plain --warning-mode summary
```

Do not publish a release from a dirty or unintended branch. Verify the version, changelog section, generated APK, and GitHub Actions result before distributing it.
