# Jarvis phone app (Android)

Listens for "Hey Jarvis" in the background, even with the screen off, then sends what you say next to the Jarvis brain and speaks the answer.

* The wake word runs on the phone (openWakeWord models). Nothing is sent until it hears "Hey Jarvis".
* Only one paired phone can use it. The phone makes a key in its secure hardware; `/pair` in Telegram gives a one-time code; every request after that is signed. `/pair off` locks it out.
* Built by the "Build Jarvis phone app" workflow on every change under `android/`. The APK is attached to the newest release.

Samsung setup: Settings > Apps > Jarvis > Battery > Unrestricted, and add Jarvis to Never sleeping apps. After a phone restart, open the app once and tap Start listening.
