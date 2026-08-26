# Raise `minSdk` 29 → 35

Scaffolding for this bin only; deleted at its close — the commit is the record. Reasoning lives in
ARCH §4 (once this slice writes it) and this doc.

**Target: `minSdk = 35`** (Android 15). The floor was set in the first Android scaffold commit
(`c1b19ea`) with **no reason recorded anywhere** — not ARCH, not the checklist, not the build
file's own comments, which explain the `compileSdk`/`targetSdk` minor-version DSL at length and
say nothing about the floor. It is an unexamined default. The usual justification for a low floor
is market reach, which is worth nothing for a single-user app with no store listing.

**Why 35 and not 36 — the toolchain decides this, and it was measured, not reasoned.** Robolectric
4.16.1 declares a required Java version per simulated SDK (`DefaultSdkProvider`): SDK 34 → Java 17,
**SDK 35 → Java 17**, **SDK 36 → Java 21**. This project compiles at Java 17 (`build.gradle.kts`
`sourceCompatibility`/`targetCompatibility`) and CI pins Java 17 (`.github/workflows/ci.yml`). So a
floor of 36 drags a JDK upgrade — the machine, CI, and the whole toolchain (Kotlin, Room's
codegen, AGP) — behind it. A floor of 35 does not.

**And it buys nothing to pay that.** Nothing in this repo is version-conditional above 35: the two
Kotlin gates are at 33 and 31, and `themes.xml`'s bar colours die at 35 by their own comment. So 35
and 36 delete an **identical** set of code. 36's entire incremental gain is sitting one release
newer and simulating Android 16 rather than 15 in tests — neither of which closes the
test-versus-device gap anyway, since the device is on 37. The JDK move is therefore **deferred, not
avoided**: the day an API-36 symbol actually earns its place, Java 21 is that task's cost to carry,
not this one's.

**The cost of 35, stated plainly:** any API introduced *in* Android 16 needs an `SDK_INT >= 36`
check to use — reintroducing exactly the kind of branch this bin exists to delete. Nothing wanted
today needs one (the notification bin's deepest reach is `pushDynamicShortcut` at API 30).

## Evidence

Both directions were run, not argued:

- **Floor 36 with the pins left at 34 fails outright** — `39 tests completed, 39 failed`, every one
  `PackageParser$PackageParserException: Requires newer sdk version #36 (current version is #34)`.
  Robolectric enforces the app's `minSdk` as a lower bound on the SDK it will simulate. This is
  what makes mismatch 2 below blocking rather than incidental.
- **Floor 35 with the pins moved to 35 passes on Java 17** — `BUILD SUCCESSFUL`, no toolchain
  change. That is the route this plan takes.

## Mismatches found, and what happens to each

1. **`android/app/build.gradle.kts:32`** — `minSdk = 29` → `35`. The value itself.

2. **`@Config(sdk = [34])` across 34 test files** — → `[35]`. **This is not incidental and not
   deferrable**: Robolectric refuses to simulate an SDK below the app's own floor (see *Evidence*),
   so leaving these at 34 fails the entire Robolectric suite the moment the floor moves. It rides
   in the same commit for that reason — see *Slice*.

   The comment above `MessageCacheTest.kt`'s pin also **states something now false** — *"SDK 34 is
   the newest that runs on Java 17"* — which was true when written and was overtaken by a
   Robolectric upgrade: 35 runs on 17 too. It must be corrected rather than carried, and its
   meaning changes as well: at floor 35 the pin stops being a *choice* and becomes **required**,
   because Robolectric defaults to `targetSdk` (37) and its table tops out at 36. Rewrite the
   comment to say that, and to say what it costs: tests simulate Android 15 while the device runs
   17, which remains a real gap, still accepted, and now smaller than it was.

3. **`NotificationPermission.kt`** — `shouldAskNotificationPermission(sdkInt, granted,
   alreadyAsked)` gates on `TIRAMISU` (33). At floor 35 the permission always exists, so the
   function collapses to `!granted && !alreadyAsked` — a two-term boolean AND with no decision left
   to isolate. **Resolution: fold into its one call site and delete the file.** The function was
   extracted *because* the SDK gate was a real branch worth naming and testing directly; once the
   gate is gone there is nothing left that reading the inline expression doesn't already say, and
   CLAUDE.md forbids carrying what nothing reads.

4. **`JarvisNavHost.kt:323,327`** — the `SDK_INT >= TIRAMISU` check feeding `granted`, and the call
   into the function above. Both go with 3: `granted` becomes a bare
   `ContextCompat.checkSelfPermission(...) == PERMISSION_GRANTED`, and the call becomes
   `if (!granted && !alreadyAsked)`. Two imports come out with it: `android.os.Build` — the file's
   other `Build` use, line 241, is the fully-qualified `android.os.Build.MODEL` and needs no import
   — and `shouldAskNotificationPermission`.

5. **`NotificationPermissionTest.kt`** — five cases, and they divide honestly. **Three are gone by
   construction, not by oversight**: "asks on API 33+", "does not ask below API 33", and "below API
   33 stays a no-op" all assert a branch floor 35 makes *unreachable*, not merely untested. The
   other two ("already granted", "already asked") are still meaningful conditions — but there is no
   function left to call them on after 3, and a two-term AND inlined at its only call site does not
   earn a dedicated test file. **Resolution: delete the file, and say what that costs** — this repo
   has no `JarvisNavHost` unit test to fold them into, so the once-per-install behaviour becomes
   **device-verified only**. That is a real reduction in coverage, accepted deliberately, and it is
   why the glass check below names it explicitly rather than leaving it to be noticed.

6. **`Theme.kt:195`** — `dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S` →
   `dynamicColor`. `S` is 31, below floor 35, so the check is always true when reached. This line is
   the file's only `Build.` use, so `import android.os.Build` comes out too.

7. **`themes.xml:8-11`** — `android:statusBarColor` / `android:navigationBarColor`, whose own
   comment says *"Ignored from API 35 on, where edge-to-edge is enforced and the bars are always
   transparent. Kept for API 29-34, which we still support."* At floor 35 every device ignores them.
   **Resolution: delete both items and the comment.** No visual change is expected and none is
   intended — the bars stay transparent because the platform enforces it, not because of these
   lines. Dead configuration, not a dropped feature.

8. **`docs/design/push.md` §14** — *"the OS bundles them on its own (`minSdk` 29)"*. The claim holds
   above 29; only the cited number goes stale. **Resolution: `29` → `35`.**

9. **ARCH `D33`** — *"needs no permission at `minSdk = 29`"*. Same shape as 8 — the MediaStore
   scoped-storage behaviour it cites is unchanged, only the number drifts. **Resolution:**
   `29` → `35`.

10. **ARCH gains the decision itself.** A row in the §4 locked-decisions table: the floor, the
    target, and the criterion — an unexamined scaffold default, raised to the point where the code
    stops needing to know the difference, with 36 declined because it costs a JDK upgrade for an
    identical diff. **This is the point of the bin.** The next person who asks "why this floor?"
    should find an answer instead of a `git blame` that leads to a commit message which never
    mentions it.

11. **`docs/archive/*`** — mentions of `minSdk 29` are history. **Not touched.**

**No checklist entry** — the owner's call; the commit is the record.

## Investigated, not on the mismatch list

- **`androidx.core:core-splashscreen` — kept, deliberately.** The library exists to backport the
  Android 12 splash screen, and floor 35 is above where that backport matters. But `MainActivity`
  does not call it only for the backport: it uses `setKeepOnScreenCondition` and
  `setOnExitAnimationListener`, convenience the platform's own `android.window.SplashScreen` has no
  direct equivalent for — native code has to fake "hold the splash" with a hand-rolled
  `ViewTreeObserver.OnPreDrawListener`. That is real rework on a feature already tuned and shipped
  (`P9.1`/`P9.2`, `themes.xml`'s `Theme.SplashScreen` parent, the cold-start hand-off), for zero
  behavioural gain, since the library already takes the native path on every device this app runs
  on. Not a slice; nothing here changes.
- **Other dependencies** — `libs.versions.toml` checked; nothing else is `minSdk`-gated or branches
  on API level in a way this repo exercises.
- **Versioned resource dirs** — only a plain `values/` exists.
- **Lint baselines/suppressions** — none exist.
- **`AndroidManifest.xml`** — nothing version-gated.
- **`@RequiresApi`** — none anywhere in `app/src`.

## Slice

**One commit.** Mismatch 2 is why: the floor raise without the Robolectric bump fails 34 test files,
and the Robolectric bump without the floor raise is a change with no reason to exist. Splitting them
ships a knowingly broken intermediate commit. Nothing else here is independently useful in any
order.

### Raise the floor, delete what it makes unreachable · independent

**Goal.** `minSdk = 35`, every branch that existed only for a lower floor gone, the Robolectric pins
moved with it, and ARCH recording why.

**Files.**
`android/app/build.gradle.kts` ·
34 × `android/app/src/test/**/*.kt` (`@Config` pins) ·
`android/app/src/main/java/com/jarvis/app/messaging/NotificationPermission.kt` *(deleted)* ·
`android/app/src/test/java/com/jarvis/app/messaging/NotificationPermissionTest.kt` *(deleted)* ·
`android/app/src/main/java/com/jarvis/app/ui/navigation/JarvisNavHost.kt` ·
`android/app/src/main/java/com/jarvis/app/ui/theme/Theme.kt` ·
`android/app/src/main/res/values/themes.xml` ·
`docs/JARVIS_APP_ARCHITECTURE.md` (§4 table, `D33`) ·
`docs/design/push.md` (§14)

**Done when.** `minSdk = 35`. Mismatches 1–10 applied exactly as resolved. `grep -rn` over `app/src`
returns nothing for `shouldAskNotificationPermission`, `VERSION_CODES.TIRAMISU`, or
`VERSION_CODES.S`, and no `@Config(sdk = [34])` survives. No unused import in either edited file.
The full unit suite is green at its existing count — **1593 tests, zero failures** — not merely
"green", since deletions here remove tests and a shrinking count must be the ones this plan named
and no others. Debug assemble clean. ARCH §4 states the floor, the target and the criterion in the
same shape as the table's other rows; `D33` and `push.md` §14 read `35`.

## On the device (the owner's glass check, not a test)

- Fresh install on the API-37 phone: it installs (floor 35 ≤ device 37) and launches.
- Signed in and reaching Chat for the first time, the `POST_NOTIFICATIONS` dialog appears **exactly
  once**. This is now the *only* place that gate is exercised at all — its unit coverage is deleted
  by mismatch 5, so this check is carrying it.
- Cold start still shows the platform splash and hands off to Chat's icon with no flash and no
  frozen frame — the thing `core-splashscreen` was kept for.
- Status bar and navigation bar still render correctly with `themes.xml`'s colour items gone. **No
  visible difference is expected** — edge-to-edge was already enforced on this device before the
  change. That expectation is precisely what is being checked.
