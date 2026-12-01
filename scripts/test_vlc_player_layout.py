#!/usr/bin/env python3
"""Source-contract regression checks for the Android VLC surface lifecycle."""
from pathlib import Path
import re
import unittest

SOURCE = Path(__file__).resolve().parents[1] / "android/app/src/main/java/com/riwaq/vod/MainActivity.java"


def method_body(source: str, signature: str) -> str:
    start = source.find(signature)
    if start < 0:
        raise AssertionError(f"Missing method: {signature}")
    opening = source.find("{", start)
    depth = 0
    for index in range(opening, len(source)):
        if source[index] == "{":
            depth += 1
        elif source[index] == "}":
            depth -= 1
            if depth == 0:
                return source[opening + 1:index]
    raise AssertionError(f"Unclosed method: {signature}")


class VlcPlayerLayoutContractTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.source = SOURCE.read_text(encoding="utf-8")

    def test_player_container_is_created_outside_details_scroll(self):
        details = method_body(self.source, "private void showDetails(JSONObject item)")
        container = details.find("playerContainer = new FrameLayout(this)")
        scroll = details.find("ScrollView detailsScroll = new ScrollView(this)")
        add_container = details.find("root.addView(playerContainer")
        add_scroll = details.find("root.addView(detailsScroll")
        self.assertGreaterEqual(container, 0, "showDetails must create a dedicated player container")
        self.assertGreaterEqual(add_container, 0, "player container must be attached to root")
        self.assertGreaterEqual(scroll, 0, "details ScrollView must still exist")
        self.assertGreaterEqual(add_scroll, 0, "details ScrollView must be attached to root")
        self.assertLess(add_container, add_scroll, "player container must sit outside and before the scrolling details")

    def test_vlc_surface_is_attached_to_player_container_not_scroll_content(self):
        details = method_body(self.source, "private void showDetails(JSONObject item)")
        play = method_body(self.source, "private void play(String raw)")
        self.assertNotIn("details.addView(playerView", details)
        self.assertIn("playerContainer.addView(playerView", play)
        self.assertIn("playerContainer.setVisibility(View.VISIBLE)", play)

    def test_playback_controls_are_overlaid_on_video_surface(self):
        details = method_body(self.source, "private void showDetails(JSONObject item)")
        play = method_body(self.source, "private void play(String raw)")
        self.assertIn("playerControlsOverlay = new FrameLayout(this)", details)
        self.assertIn("playerContainer.addView(playerControlsOverlay", details)
        self.assertIn("playerControlsOverlay.addView(controlsPanel", details)
        self.assertNotIn("details.addView(vlcControls", details)
        self.assertIn("playerContainer.addView(playerView, 0", play)
        self.assertIn("playerControlsOverlay.bringToFront()", play)

    def test_release_detaches_surface_and_hides_container(self):
        release = method_body(self.source, "private void releasePlayer()")
        engine_release = method_body(self.source, "private void releasePlaybackForNewMedia()")
        self.assertIn("removeView(playerView)", engine_release)
        self.assertRegex(engine_release, r"playerView\s*=\s*null")
        self.assertIn("playerContainer.removeAllViews()", release)
        self.assertIn("playerContainer.setVisibility(View.GONE)", release)

    def test_tv_enters_fullscreen_automatically_and_phone_has_toggle(self):
        play = method_body(self.source, "private void play(String raw)")
        self.assertIn("if (isTelevisionDevice()) enterPlayerFullscreen()", play)
        details = method_body(self.source, "private void showDetails(JSONObject item)")
        self.assertIn('fullscreenButton = actionButton("⛶ ملء الشاشة")', details)
        self.assertIn("fullscreenButton.setOnClickListener", details)
        self.assertIn("fullscreenButton.setVisibility(isTelevisionDevice() ? View.GONE : View.VISIBLE)", details)

    def test_fullscreen_uses_same_player_surface_and_back_restores_details(self):
        enter = method_body(self.source, "private void enterPlayerFullscreen()")
        exit_method = method_body(self.source, "private void exitPlayerFullscreen(boolean restoreDetails)")
        back = method_body(self.source, "public void onBackPressed()")
        self.assertIn("fullscreenRoot.addView(playerContainer", enter)
        self.assertIn("fullscreenExitButton.setOnClickListener", enter)
        self.assertIn("detailsRoot.addView(playerContainer", exit_method)
        self.assertIn("if (playerFullscreen)", back)
        self.assertIn("exitPlayerFullscreen(true)", back)

    def test_starting_playback_preserves_existing_controls_overlay(self):
        play = method_body(self.source, "private void play(String raw)")
        release = method_body(self.source, "private void releasePlaybackForNewMedia()")
        self.assertIn("releasePlaybackForNewMedia()", play)
        self.assertNotIn("releasePlayer()", play.split("try {", 1)[0])
        self.assertNotIn("playerContainer.removeAllViews()", release)
        self.assertNotIn("playerControlsOverlay = null", release)

    def test_seek_bar_is_overlayed_and_seeks_active_player(self):
        details = method_body(self.source, "private void showDetails(JSONObject item)")
        self.assertIn("playerSeekBar = new SeekBar(this)", details)
        self.assertIn("playerControlsOverlay.addView(controlsPanel", details)
        self.assertIn("player.setTime((duration * seekBar.getProgress()) / 1000L)", details)
        self.assertIn("updatePlaybackProgress()", self.source)

    def test_audio_and_subtitle_track_selection_is_available(self):
        details = method_body(self.source, "private void showDetails(JSONObject item)")
        self.assertIn('actionButton("الصوت")', details)
        self.assertIn('actionButton("الترجمة")', details)
        self.assertIn("showTrackSelectionDialog(true)", details)
        self.assertIn("showTrackSelectionDialog(false)", details)
        self.assertIn("getAudioTracks()", self.source)
        self.assertIn("getSpuTracks()", self.source)

    def test_playback_time_formatter_is_single_and_handles_hours(self):
        self.assertEqual(self.source.count("private String formatPlaybackTime("), 1)
        formatter = method_body(self.source, "private String formatPlaybackTime(long millis)")
        self.assertIn("hours > 0", formatter)

    def test_next_episode_control_uses_same_series_order(self):
        details = method_body(self.source, "private void showDetails(JSONObject item)")
        self.assertIn('actionButton("التالي")', details)
        self.assertIn("findNextEpisode(item)", details)
        self.assertIn("private JSONObject findNextEpisode(JSONObject current)", self.source)

    def test_leaving_fullscreen_preserves_vlc_surface(self):
        exit_method = method_body(self.source, "private void exitPlayerFullscreen(boolean restoreDetails)")
        self.assertNotIn("playerContainer.removeAllViews()", exit_method)
        self.assertIn("removeView(playerContainer)", exit_method)
        self.assertIn("detailsRoot.addView(playerContainer", exit_method)
        release = method_body(self.source, "private void releasePlayer()")
        self.assertIn("playerContainer.removeAllViews()", release)


if __name__ == "__main__":
    unittest.main(verbosity=2)
