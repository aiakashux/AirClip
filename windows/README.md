# Airclip for Windows

First implementation increment: a Windows 11 x64 shell and a tested protocol-v2 foundation. The same x64 app targets Intel and AMD. This is an early development preview, not the completed sync client.

## Implemented

- WinUI window with Home, Devices and Settings navigation.
- Explicit **Add clipboard text**, local session search, exact-text Copy, Delete and Clear.
- Up to 500 text entries in memory for this session; repeated text moves to the front.
- System/light/dark appearance; existing Airclip app icon repackaged as ICO.
- Tray open/quit, close-to-tray when the tray icon is available, and re-registration after Explorer restarts. If tray setup fails, closing exits normally so the app is not stranded invisibly.
- UI-independent sync-mode policies matching Mac/Android.
- Native libsodium authenticated/sealed boxes, v2 UTF-8 transcripts, challenge generation, replay/order/session checks and wire-size bounds.
- Independent synthetic libsodium fixtures and automated tests; Windows build workflow and local build script.

## Not yet implemented

No LAN sockets/discovery, pairing handshake state machine, identity persistence, background clipboard monitoring, persistent/saved history, images/files, quick popup, global shortcuts or updates. The shell does not send data to peers and does not claim to be connected. Session items disappear on Quit; closing to tray retains them until the process exits.

The crypto library is not connected to the UI yet. It must only be used by a future transport after the full mutual-authentication handshake succeeds. Transport must serialize sequence allocation and socket sends together. Any send failure must close the session rather than reuse its counters.

## Verification recorded for this increment

- 25 core/protocol/local-session tests passed on macOS with .NET 10.0.404 and the packaged native libsodium library.
- The current Swift `PeerAuthProtocol` implementation was checked against the shared Unicode transcript fixture and matched.
- Tray interop C# compiled independently with zero warnings/errors; this does not validate Windows behavior.
- GitHub Actions run [51782282636](https://github.com/aiakashux/AirClip/actions/runs/51782282636) passed the Windows x64 build, all 25 tests, and a 12-second startup check that confirmed the full clipboard window was created. The build script also copies the app-specific PRI and compiled XAML files into the unpackaged publish folder.
- The published x64 self-contained output is in `windows/artifacts/win-x64/`. Keep the whole folder together when copying it to Windows; the `.exe` alone is not sufficient.
- Manual interaction testing on a Windows 11 PC is still pending.

## Build on the Windows PC

1. Install the **.NET 10 SDK**, version **10.0.404** (or compatible patch in that feature band). If using Visual Studio, use a current version supporting .NET 10 and Windows/WinUI development tools.
2. Copy or clone the repository onto the Windows PC. Keep the repository layout: tests load fixtures from `protocol/fixtures/`.
3. In PowerShell, from the repository root:

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\windows\scripts\build.ps1 -Run
```

The execution-policy option applies only to this PowerShell process. The script tests the core and publishes an unpackaged, self-contained development folder at `windows/artifacts/win-x64/`. Run `Airclip.App.exe` from that folder; keep all supporting files together. No signing certificate, Store account, firewall changes or administrator runtime are needed for this local-only preview.

### Windows code signing

The preview workflow can sign Airclip's executable and managed assemblies plus the bundled libsodium native DLL with Microsoft's public-trust Artifact Signing service before uploading the artifact. Until signing is configured, it deliberately publishes an unsigned preview; Windows Smart App Control can block that build or one of its DLLs.

To enable signing, the account owner must create an Azure Artifact Signing account, complete Microsoft's public-trust identity validation, create a certificate profile, and configure GitHub Actions OIDC federation for this repository. The federated identity needs the **Artifact Signing Certificate Profile Signer** role. Then add these GitHub repository Actions secrets: `AZURE_CLIENT_ID`, `AZURE_TENANT_ID`, and `AZURE_SUBSCRIPTION_ID`. Add these Actions variables: `AIRCLIP_WINDOWS_SIGNING=enabled`, `AZURE_SIGNING_ENDPOINT` (the region-specific account endpoint), `AZURE_SIGNING_ACCOUNT_NAME`, and `AZURE_SIGNING_PROFILE_NAME`. The account, identity validation, and certificate profile are created in the [Microsoft Artifact Signing quickstart](https://learn.microsoft.com/azure/trusted-signing/quickstart); the [official GitHub Action guide](https://github.com/Azure/artifact-signing-action) documents OIDC and signing inputs.

Public-trust issuance requires Microsoft's identity validation and an eligible Azure subscription. Do not use a self-signed certificate for distributed builds: it will not establish public trust on testers' PCs. Microsoft notes that new signed apps may still need time to build SmartScreen reputation.

The Windows app build requires Visual Studio MSBuild because the WinUI XAML compiler does not run correctly under the .NET CLI MSBuild host. The script locates MSBuild with `vswhere`; install Visual Studio Build Tools with MSBuild and Windows development tools if it is missing. If the build fails, keep the build output for diagnosis. Do not install a random missing DLL from a download site.

## Core tests on Mac, Windows or Linux

With the pinned .NET SDK installed:

```sh
cd windows
dotnet test tests/Airclip.Tests/Airclip.Tests.csproj --configuration Release
```

The libsodium NuGet package supplies native libraries for supported runtime identifiers. Test keys in `protocol/fixtures/peer-v2.json` are public synthetic test material and must never become real device identities. `generate_peer_v2.py` documents independent fixture generation using a system libsodium installation; it is not required for ordinary test runs.

## Windows manual smoke check

1. Launch, copy Unicode text (including leading spaces/newlines) in another app, and select Add clipboard text. Select it, Copy, and paste back; text must remain exact.
2. Add several items, repeat an item, search, delete and clear. Repeated text must not create duplicate entries; Clear must not change the system clipboard.
3. Switch System/Light/Dark; verify text and buttons at 100%, 150% and 200% display scaling.
4. Close the window, reopen from the tray, then choose Quit. The process and tray icon must disappear. Restarting starts an empty local session.
5. Restart Explorer while Airclip runs; verify its tray icon returns and can reopen the window. Test minimize/reopen and multiple monitors.
6. Copy an image/file without text: Add clipboard text should explain that this preview supports text only.

No real-device sync test is claimed at this increment. The next milestone is persisted identity plus paired, authenticated text transport with Mac and Android.

## Dependencies and decisions

- .NET SDK 10.0.404; Windows App SDK 2.7.0; libsodium native package 1.0.22. Versions were checked against package feeds during implementation.
- [Windows App SDK stable releases](https://learn.microsoft.com/windows/apps/windows-app-sdk/release-channels)
- [Self-contained WinUI deployment](https://learn.microsoft.com/en-us/windows/apps/package-and-deploy/self-contained-deploy/deploy-self-contained-apps)
- [libsodium authenticated encryption](https://doc.libsodium.org/public-key_cryptography/authenticated_encryption)
- [Full implementation plan](../docs/WINDOWS_IMPLEMENTATION_PLAN.md)

The Windows core follows the current LAN v2 source contract. The older backend-only ordering and 20-item notes in `agent.md` apply to the legacy relay design; this new client was explicitly authorized against the current Windows plan. No Mac, Android or backend source behavior is changed in this increment.
