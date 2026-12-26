# Implementation decisions

## Android and navigation

The app uses one module, constructor injection, Compose Material 3 and Navigation Compose. Compact layouts use bottom navigation. Larger windows use a rail and responsive content. Preferences use DataStore. Auth secrets and their storage policy are independent of preferences.

The debug build uses the `.dev` application ID suffix and keeps separate app data from the release build. Both can use the same Android test certificate. The debug variant includes its package ID in the hashed Cast reporting identity, so both builds can use the same Jellyfin account without reporting one another's playback. [Android ID scope](https://developer.android.com/reference/android/provider/Settings.Secure#ANDROID_ID)

The compile SDK is 37.1 to meet the Compose 1.13 AAR metadata requirement. The app targets 37 and requests `ACCESS_LOCAL_NETWORK` on Android 17 because it connects directly to a user-selected Jellyfin host. The user sees the Android runtime permission UI. [Android local network permission](https://developer.android.com/privacy-and-security/local-network-permission)

## Playback and discovery

`PlaybackEngine` selects the output, coordinates transfers and serialises commands. A move checks the order of queue occurrences after waiting for the command lock and again against the receiver before sending. Clear upcoming also checks the current occurrence. Another sender can still change the queue between the final check and the receiver processing the command.

`DraftQueue` holds silent selections. `PhonePlayback` owns local sources and decoder retries. `CastQueueController` plans writes and recovery through `CastPeer`, while `CastQueueView` builds snapshots from receiver observations. A new connection invalidates cached metadata even when the receiver reuses item IDs.

`PlaybackSession` selects the player exposed to Android and limits controller commands. `PlaybackPresentation` updates progress every 500 ms with subscribers and every 15 seconds during background playback. Missing Cast metadata temporarily uses the faster interval. Progress updates reuse the queue. `PlaybackReporting` delivers Jellyfin events in order and skips pending events from a previous account.

A MediaSessionService owns ExoPlayer and the Media3 RemoteCastPlayer. The application exposes a stable controller to Compose while the service owns the players. The official Cast picker selects the receiver. The app disables automatic remote-to-local transfer, so session loss cannot restart the phone queue. A new receiver selection does not load tracks. The app issues a separate command after the user chooses to play or explicitly requests a transfer.

Media3 1.11.1 defaults to ExoPlayer’s shared receiver (`A12D4273`). The Android label cannot rename it. A [registered Styled Media Receiver](https://developers.google.com/cast/docs/registration) provides the Conductor name without hosting receiver code. The sender can supply its ID via `CastParams.Builder.setReceiverApplicationId`. Changing IDs selects a separate Cast application, so test on an idle device.

The active receiver is the queue authority. Queue mutations address receiver item IDs and reconcile with receiver callbacks. The service couples Media3 transport and the Cast sender queue API in one adapter. This also keeps token-bearing stream URLs away from UI state and MediaSession projections. [Media3 Cast](https://developer.android.com/media/media3/cast/create-castplayer) · [Cast queueing](https://developers.google.com/cast/docs/android_sender/queueing)

The sender application uses the exact 1.11.1 CastParams API. The unversioned Android documentation may describe APIs that differ from the stable artifact. [Media3 1.11.1 source](https://github.com/androidx/media/tree/1.11.1/libraries/cast)

## Network

The Android cleartext setting allows runtime-supplied hosts while the app's clients enforce private LAN addresses, user consent and redirect restrictions. The receiver makes its own HTTP requests and the app cannot enforce Android's network restrictions on the receiver. Phone-side endpoint checks verify a Jellyfin server identity and cannot measure reachability from the speaker. [Android network security configuration](https://developer.android.com/privacy-and-security/security-config)

Manual server entry is supported throughout onboarding and server changes. Automatic Jellyfin discovery is omitted from this version. No public service or proxy is required.

## Receiver limits and reporting

The sender budgets 48 KiB per Cast queue message, with conservative JSON escaping and at most 40 entries per message. It accepts up to 1,500 entries per receiver queue. Batches advance only after receiver acknowledgement and readback. After an ambiguous result, a remaining suffix is resumable only once receiver readback identifies the attempted entries at the intended position. Actual speaker capacity may be lower. Cast offers no atomic queue revision check across senders, so incompatible updates are surfaced by readback.

Live shuffle reorders upcoming receiver IDs. The original upcoming order can be restored until the next queue edit. Shuffle play randomises the whole selection once. An owned single-item Cast queue can retry once in compatibility MP3 after a definite decoder error. Ambiguous or multi-item errors leave the receiver queue available for inspection or explicit action. Local playback also has a one-time decoder fallback.

Cast items carry an opaque origin hash separately from the account marker. Only the origin installation reports playing activity to Jellyfin. A second sender using the same account can edit owned items without reporting the origin's play session. Reporting pauses while the originating sender is absent.

## Jellyfin compatibility

The pinned SDK 1.9.4 targets the Jellyfin 12.4 API schema and advertises Jellyfin 12.0 and later. Automated SDK fixtures cover that schema. Physical Jellyfin streaming and older servers require separate verification.

Jellyfin 12.4 can return the same playlist entry ID for repeated tracks. Each occurrence has its own UI row and can be played in order. The app refuses an individual move or removal when the server cannot identify one occurrence unambiguously. Before mutation it verifies uniqueness through the current playlist, and the API has no conditional write to rule out an edit by another client after this check. Receiver queue duplicates use distinct receiver item IDs.
