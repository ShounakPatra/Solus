# Kotlin and Android idioms

## Kotlin basics
- Prefer `val` over `var`; make data classes immutable and use `copy()` to change them.
- Null safety: `?.` safe call, `?:` default, `let` for non-null blocks. Avoid `!!`; use `requireNotNull` or `checkNotNull` with a message when a value must exist.
- `when` as an expression, exhaustive over sealed types, with no `else` so the compiler flags new cases.
- Sealed interface or class for states: `Loading`, `Success(data)`, `Error(message)`.
- Collections: `map`, `filter`, `groupBy`, `associateBy`, `firstOrNull`, `sumOf`. Use `asSequence()` for long chains over big lists.
- Default and named arguments replace most overloads.
- Extension functions add helpers without inheritance; keep them close to where they are used.
- Scope functions: `let` (transform a nullable), `apply` (configure an object), `also` (side effect), `run` and `with` (compute a result).
- String templates: `"Hello $name, ${items.size} items"`.
- `object` for singletons, `companion object` for constants and factories, `const val` for compile-time constants.

## Android architecture
- Single-activity app, Jetpack Compose UI, a ViewModel per screen, state exposed as `StateFlow`.
- Unidirectional data flow: UI sends events to the ViewModel, the ViewModel updates state, the UI renders state.
- Repository classes hide data sources (network, Room database, DataStore).
- Hold no `Context` or View in a ViewModel; use `AndroidViewModel` with the application context only when needed.

## Compose essentials
- Composables are functions of state; keep them free of side effects.
- `remember` keeps a value across recompositions; `rememberSaveable` also survives rotation and process death.
- Hoist state: pass `value` and `onValueChange` down instead of owning state in leaf composables.
- `LaunchedEffect(key)` runs a coroutine when the key changes; `DisposableEffect` cleans up.
- Collect flows with `collectAsStateWithLifecycle()`.
- Give lazy lists stable `key`s.

## Lifecycle and storage
- Do not block the main thread: disk, network and heavy parsing go to `Dispatchers.IO` or `Default`.
- Preferences: DataStore. Structured data: Room. Secrets: Keystore-backed storage, never plain files.
- Request permissions at the moment of use and handle denial.
- Handle configuration changes and process death: save what the user would be annoyed to lose.

## Gradle and quality
- Use a version catalog (`libs.versions.toml`) for dependency versions.
- Run lint and unit tests before committing; keep `minSdk`, `targetSdk` and `compileSdk` consistent with the project.
- Log with `Log.d` or Timber and never log personal data.
