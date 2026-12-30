# Changelog

## Unreleased
- Pin the Android CI actions and Gradle distribution checksum, and run release lint and emulator tests in CI.
- Cancel a move if the queue changes while it waits. Cancel Clear upcoming if the queue or current track changes.
- Discard queued playback reports when switching accounts.
- Choose an output from the title bar and keep playback controls visible while scrolling Queue.
- Refresh Search and Playlists from Jellyfin and see progress during longer queue operations.
- Grant Cast consent on first use and continue the selection if the output and queue are unchanged.
- Update Guava for Android and pin patched build and lint dependencies.

- Check the song order again before playing a selected row and warn when only part of a playlist addition succeeds.
- Clear recent searches when changing accounts. Show when another action is still in progress.
- Honour Play next and Jump before the queue has started.
- Allow disconnecting during Cast setup, time out stalled connections and limit retries for missing queue details.
- Reduce background playback updates and shuffle upcoming phone tracks in a batch.
- Load playlist permissions on demand and reuse recently downloaded catalogue pages.
- Support a registered Conductor Cast receiver through the optional `conductor.castReceiverId` build setting.
- Drop playback commands if the output changes while they wait. A delayed seek also checks which copy of a song is playing.
- Give the output its own line in the mini-player, show device volume as a percentage and announce seek times to screen readers.
- Reduce unnecessary updates while scrolling the alphabet in Library.

## 0.1.0

- Added Jellyfin account setup, music library selection, grouped search and a browsable music catalogue.
- Added Jellyfin playlist management and a playback queue with occurrence-specific actions.
- Added Google Cast and explicit phone playback with separate stream authentication and a shared Android media session.
- Added adaptive Material 3 navigation, appearance settings, an original themed icon and a physical acceptance checklist.
- Added side-by-side Conductor Dev and Conductor installs with opt-in Android test signing for the release build.
- Adopted a GPLv3 Section 7 linking exception for the bundled Google Cast client libraries and added it to the app's licence notices.
- Show when a speaker connection fails and distinguish an unreachable speaker server address from an unexpected Jellyfin response. Added redacted ADB diagnostics for Cast failures.
- Added in-place Library search and a draggable alphabet index for Artists and Albums. Closing Library search returns to the previous browse position.
- Added edge scrolling and a drop position when dragging entries in Up next and playlists.
- Reuse alphabet jump results while browsing a catalogue and fetch the final short range together during a cold jump.
- Show the active order on the Library sort chip and add Move to top and Move to bottom for Up next and editable playlists.
