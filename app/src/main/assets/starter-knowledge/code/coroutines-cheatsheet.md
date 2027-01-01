# Kotlin coroutines and Flow cheat sheet

## Building blocks
- `suspend fun` can pause without blocking a thread; call it only from another suspend function or a coroutine.
- Builders: `launch` (fire and forget, returns `Job`), `async` (returns `Deferred`, read it with `await()`), `runBlocking` (blocks a thread; for tests and `main` only).
- `coroutineScope { }` waits for its children and fails if one fails. `supervisorScope { }` lets children fail independently.
- `withContext(Dispatchers.IO) { }` switches threads and returns a value.

## Dispatchers
- `Main`: UI work. `Default`: CPU-heavy work. `IO`: blocking I/O such as files and sockets. `Unconfined`: rarely right.
- Inject dispatchers instead of hard-coding them, so tests can replace them.

## Scopes on Android
- `viewModelScope` is cancelled when the ViewModel clears.
- `lifecycleScope` follows an Activity or Fragment; use `repeatOnLifecycle(Lifecycle.State.STARTED)` to collect flows safely.
- In Compose, `rememberCoroutineScope()` for event handlers and `LaunchedEffect` for work tied to composition.
- Avoid `GlobalScope`; it has no owner and leaks work.

## Parallel work
```kotlin
suspend fun load() = coroutineScope {
    val a = async { fetchA() }
    val b = async { fetchB() }
    a.await() to b.await()
}
```

## Cancellation
- Cancellation is cooperative: suspending calls check it; in a tight loop call `ensureActive()` or `yield()`.
- Never swallow `CancellationException`; if you catch `Exception`, rethrow it.
- Clean up in `try { } finally { }`; use `withContext(NonCancellable)` for cleanup that must suspend.
- `withTimeout(ms)` throws on timeout; `withTimeoutOrNull` returns null instead.

## Errors
- An exception in `launch` goes to the parent scope. In `async`, it is thrown at `await()`.
- Handle expected failures with `try/catch` or `runCatching` close to the call.

## Flow
- Cold `Flow` runs per collector: `flow { emit(x) }`, operators `map`, `filter`, `catch`, `onEach`, `debounce`, `distinctUntilChanged`, `flatMapLatest`, `combine`, `zip`.
- `flowOn(dispatcher)` changes the upstream dispatcher only.
- `StateFlow` always holds a current value (good for UI state). `SharedFlow` is for events with configurable replay.
- `stateIn(scope, SharingStarted.WhileSubscribed(5_000), initial)` turns a cold flow into UI state.
- `catch { }` handles upstream errors only; collector exceptions need their own handling.

## Testing
- Use `runTest` and `StandardTestDispatcher`; advance virtual time with `advanceUntilIdle()`.
