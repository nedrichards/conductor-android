# Contributing to Conductor

Conductor is for finding music on Jellyfin and controlling the queue on a Cast speaker. Keep changes focused on that experience. Playback on the phone always needs an explicit choice.

Start with the [build instructions](README.md#build-and-test). Model behaviour belongs in JVM tests under `app/src/test`. Exercise UI changes with the synthetic server and player under `app/src/androidTest`. Use string resources and check dark mode, large type and screen reader labels.

For playback changes, try the following with a test account and a disposable queue.

- Add the same song twice. Move and remove just one copy.
- Start playback on a speaker. Disconnect, change the queue from another controller and reconnect. Check that the app follows the speaker and the phone stays silent.
- Change outputs while preparing a queue. Check that the new output receives no stale commands.
- Test a speaker group and a long playlist. Distinguish receiver acknowledgement from hearing audio.

In a pull request, explain what changed for the listener, which tests ran and which hardware checks remain. Use synthetic data in screenshots and reports. Leave credentials, private server addresses, signing keys and APKs out of Git. Update [dependency notices](THIRD_PARTY_NOTICES.md) when changing bundled libraries.
