# Riwaq VLC Player Surface Fix Implementation Plan

> **For agentic workers:** Execute inline in this session. Each task uses TDD and is independently verifiable.

**Goal:** Keep the VLC video surface visible in a dedicated fixed player region and safely release/recreate it when changing details screens.

**Architecture:** `MainActivity` owns a per-details `FrameLayout` player container outside the scrolling metadata. The VLC layout is created on demand, reparented into that container, and detached/cleared during release.

**Tech Stack:** Android Java, Android Views, LibVLC 3.6.5, Python unittest source-contract checks, GitHub Actions Gradle build.

**Spec:** User-approved repair of the two VLC UI lifecycle/layout defects in PR #4; no Supabase, R2, Worker, or authentication changes.

## Global Constraints
- Keep cloud playback authentication and temporary URLs unchanged.
- Do not modify Supabase, Cloudflare R2, Worker secrets, or production configuration.
- Do not merge PR #4.
- Build a debug APK through the existing Android workflow.

## Review Focus
- The player container must be outside the details ScrollView and hidden until playback starts.
- VLCVideoLayout must be parented exactly once to the current player container.
- Switching details and Activity stop/destroy must detach/release the old VLC surface safely.
- Playback controls must continue to target the active MediaPlayer.
- Direct and authenticated cloud playback URL validation must remain unchanged.

---

### Task 1: Add regression checks

**Files:**
- Create: `scripts/test_vlc_player_layout.py`

**Interfaces:** The script reads `android/app/src/main/java/com/riwaq/vod/MainActivity.java` and verifies the layout/lifecycle contract.

- [ ] Write tests for a dedicated player container outside ScrollView, attach/reparent during play, and detach/reset during release.
- [ ] Run the tests against current source and verify expected failures.

### Task 2: Fix VLC surface layout and lifecycle

**Files:**
- Modify: `android/app/src/main/java/com/riwaq/vod/MainActivity.java`

- [ ] Add a hidden 240dp FrameLayout between the back button and details ScrollView.
- [ ] Create/reparent VLCVideoLayout into the container when play starts; show the container.
- [ ] Remove the VLC surface from its parent and reset it on release; hide and clear the container.
- [ ] Remove the old VLCVideoLayout insertion inside the scrolling details.

### Task 3: Verify and package

**Files:**
- Modify: `.github/workflows/android-build.yml`

- [ ] Run the Python regression checks before Gradle.
- [ ] Run the existing Gradle assembleDebug build and upload the APK artifact.
- [ ] Inspect the resulting workflow and artifact; leave PR #4 unmerged.
