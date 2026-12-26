# Translation queue comparison

Android 8.0 AOSP x86 emulator, software CPU emulation, Kotlin 2.1.0, D8 min API 26. The harness runs in app_process with Telegram type stubs and a synthetic provider. It exercises the text queue and entity handling, not an installed entinyGram APK, Telegram login, chat UI or an external translation service.

| Harness label | Source | Run 1 | Run 2 |
|---|---|---|---|
| 2 | c402281 (Release 2 text path) | 180/180 | 180/180 |
| 3 | 9e99476 (Release 3) | 174/180 | 174/180 |
| 4 | 400189e (candidate) | 180/180 | 180/180 |

Each run submits the same 180 messages with URLs per queue. The host server in serve.py delays replies and injects a 503 every 19th first request, a closed connection every 23rd and an empty response every 30th. Success requires the expected prefix and intact original text including the URL. The six blank responses reproduce a queue regression. The original user's provider and failure remain unknown.

The stress job in ../.github/workflows/translate-verify.yml shows the invocation for API 33. For the local run, use API 26 and x86, compile the Kotlin sources against Android and JSON classes, and supply kotlin-stdlib to D8. Start serve.py, reverse port 18787 with adb, push the dex jar after the data partition mounts, and run MainKt. One relaunch before remounting the jar failed at class loading and was restarted.

## Local output

```
version=2 successes=180 callbacks=180
version=3 successes=174 callbacks=180
version=4 successes=180 callbacks=180
version=2 successes=180 callbacks=180
version=3 successes=174 callbacks=180
version=4 successes=180 callbacks=180
PASS
```

The APK build and full application tests remain unverified.
