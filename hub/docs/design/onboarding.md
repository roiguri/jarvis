# Onboarding — invariants

The client's onboarding subsystem: connect → confirm → verify → sign-in → the
session it persists, and the startup routing that reads it back. What follows is
what must stay true, and what breaks if it changes — not a walkthrough of the code.

## The session swap is ordered, and the order is the security

`SessionRepository.signIn` captures the previous session **before** the network
call, writes the new **connection first and token last**, and revokes the old
device **only after** the new session is stored. Each step guards a different
failure:

- **Capture-before-anything** is what stops a hostile pairing link from signing you
  out of your real server: a sign-in that never authenticates past cannot tear down
  a session it never reached. A failed sign-in leaves the existing session *untouched*
  — `SessionSwitchTest` asserts exactly this, and it is the whole point of the suite.
- **Connection first, token last** means a crash between the two writes leaves a
  recoverable "needs sign-in", never a half-signed-in limbo. `resolveStartup` reads
  the pair and treats connection-without-token as `NeedsSignIn`.
- **Revoke last, best-effort** means an unreachable old server cannot fail a sign-in
  that already succeeded, and a still-valid token is never stranded on a server the
  app is about to forget.

If you reorder any of these — revoke before store, token before connection — the
tests may still pass on final state alone, so `SessionSwitchTest` snapshots the
stores **at the instant revoke fires** to pin the order itself. Don't weaken that
back to end-state assertions.

## The device token's blast radius sets how it is stored

The token is not a read-only credential: it can send messages, which drives an
agent holding shell and filesystem tools. So it is AES-GCM–wrapped by an
`AndroidKeyStore` key (the key never leaves the secure element), ciphertext in
DataStore, and `allowBackup=false` so it cannot be lifted out of a backup. A
decrypt failure — a factory reset wipes Keystore keys but restores app data —
resolves to `null` ("sign in again"), **never a crash**. The token leaves
`SessionRepository` only for an `Authorization` header: never a ViewModel's state,
a saved-state bundle, or a log.

## Confirm-before-credential guards the deep-link path only

A pairing link or QR *chose* the host, and the next thing the app does is ask for a
password — so a `jarvisapp://connect` payload **always** routes to the confirm
screen first, never straight to verify or sign-in. Manual URL entry does **not**
confirm: the user typed the host, so there is nothing to second-guess. Keep these
two paths distinct — collapsing them either adds friction the design rejects
(confirming what you typed) or removes the one check that a link cannot bypass.

Verify accepts a conformant `/v1/health` from anyone, so it is *not* the trust
boundary — the confirm screen is. A payload naming a look-alike host sails through
verify; only the surfaced, monospace, must-accept host on the confirm screen stops
it.

## A pairing link is an event, not state

The link is consumed off the launch intent (`intent.data = null`) the moment it is
read, because the intent outlives a config-change recreate — leave it on and a
rotation re-fires the same link. `launchMode="singleTask"` is what lets a link
tapped while the app runs reach the *live* instance via `onNewIntent` instead of
stacking a second activity and a second NavHost. A newer link **supersedes** any
confirm already showing (`popUpTo<ConnectConfirm>`), so two links never stack and a
second host is never silently ignored.

## Startup routing runs before the first frame — and never crashes it

The splash is held (`setKeepOnScreenCondition`) until `resolveStartup()` has read
the persisted session, so a signed-in user is routed to their home without Welcome
flashing past. Two constraints ride with it:

- **A read failure degrades to onboarding, never crashes.** `resolveStartup` sits on
  the very first frame now; a corrupted session store must land the user on Welcome,
  the same way `SecureTokenStore` resolves a decrypt failure to null. The guard is at
  the call site — keep it.
- **The token is not validated against the server at launch.** There is no cheap
  authenticated probe, and blocking the first frame on a network round-trip is the
  wrong trade — a stale or revoked token is discovered on the first authenticated
  call and handled there.
- **The persisted-session read runs off the main thread.** `resolveStartup()` is
  launched on the default `Main` dispatcher, but `KeystoreTokenStore.read` wraps its
  Keystore/AES-GCM unwrap in `Dispatchers.IO` — it used to run inline on the UI
  thread, which StrictMode flagged as a `DiskReadViolation` at launch and stalled the
  cold-start first frame through it. Correctness was never at stake (the splash is
  held regardless either way), but the stall was real.
- **The splash hands off differently per destination.** On a cold start into **Chat**
  the splash is *held over the thread's first load* (`setKeepOnScreenCondition`, until
  the chat reports its first page ready — capped so it can never hang) and then
  dismissed with a fade (`setOnExitAnimationListener`), so its centered icon dissolves
  onto the top bar's own icon underneath. This leans on the system splash on purpose:
  it already owns a centered icon on our background and covers the expensive first
  frame, so there is no second copy to hand-animate (`MainActivity`, `SPLASH_FADE_MS`).
  Everywhere else the splash is removed **instantly**, with no exit animation: **Welcome**
  reproduces the mark at the exact splash position and size, so an instant hand-off is
  seamless there; the **Menu** stand-in and the rare `SignIn` recovery have no centered
  mark, so the icon pops — **accepted**, they are not the signed-in home. Reduced motion
  removes instantly too.
- **The debug build breaks that seamlessness on purpose.** Its splash mark carries an
  amber wash (a `splash_icon` override in the debug source set), so a debug cold start is
  recognisable from the first frame; the hand-off onto the untinted mark underneath is
  therefore a visible tint change in debug only. The page behind the splash is unchanged.
  Release keeps the seamless hand-off, and is the build to judge it on.

## The signed-in home is a moving target

In M1 the signed-in landing is the **Menu** — both sign-in success and startup
routing (`SignedIn → Menu`) point at it. In M2 that becomes **Chat**, and both move
together: they must always name the same "home". The menu's back arrow is a no-op
until chat sits behind it — it is the shared top-bar header, wired, with nothing to
pop yet.

## Two settled contract facts

- **The connect discriminator is `service == "jarvis-app-hub"`.** Health carries no
  `ok` field; a body that parses but names a different service is *not* Jarvis.
- **Agent-agnostic:** no agent identity travels on the wire or in the QR — the app
  hardcodes "Jarvis". `print-qr` emits `base_url` and nothing else.
