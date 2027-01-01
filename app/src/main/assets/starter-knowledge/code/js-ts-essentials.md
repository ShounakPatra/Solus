# JavaScript and TypeScript essentials

## Language core
- Use `const` by default, `let` when reassigning, never `var`.
- Equality: `===` and `!==`. Falsy values: `false`, `0`, `""`, `null`, `undefined`, `NaN`.
- Optional chaining `a?.b?.c`; nullish coalescing `x ?? fallback` (only null or undefined, unlike `||`).
- Destructuring and spread: `const { id, ...rest } = obj;` and `[...list, item]` for immutable updates.
- Arrow functions keep the surrounding `this`; template strings use backticks.
- Arrays: `map`, `filter`, `reduce`, `find`, `some`, `every`, `flatMap`, `includes`. `sort` mutates and compares as strings by default: pass `(a, b) => a - b` for numbers.
- Objects: `Object.entries`, `Object.fromEntries`, `structuredClone` for deep copies.
- Modules: `import { x } from "./x.js"` and `export`. Default exports make renaming harder; prefer named exports.

## Async
- A `Promise` represents a future value; `async` functions return one, and `await` pauses inside them.
- Run independent work in parallel: `await Promise.all([a(), b()])`. `Promise.allSettled` collects failures as well.
- Always handle rejections with `try/catch` or `.catch`.
- `fetch` only rejects on network failure; check `response.ok` yourself.
```js
async function getJson(url) {
  const res = await fetch(url);
  if (!res.ok) throw new Error(`HTTP ${res.status}`);
  return res.json();
}
```

## Browser and DOM
- `document.querySelector`, `addEventListener`, `classList.toggle`, `dataset`.
- Never put untrusted text in `innerHTML`; use `textContent`.
- Debounce input handlers; use event delegation for long lists.

## TypeScript
- Types describe shape: `type User = { id: number; name: string; email?: string }`.
- Unions and narrowing: `type Result = { ok: true; value: T } | { ok: false; error: string }`, then check the `ok` field.
- Prefer `unknown` over `any`, then narrow. Turn on `strict` in `tsconfig.json`.
- Generics: `function first<T>(items: T[]): T | undefined`.
- Utility types: `Partial<T>`, `Pick<T, K>`, `Omit<T, K>`, `Record<K, V>`, `ReturnType<F>`.
- `as const` keeps literal types; `satisfies` checks a value without widening it.

## Tooling and safety
- npm: `npm ci` for reproducible installs, commit the lockfile, audit dependencies.
- Format with Prettier, lint with ESLint, test with Vitest or Jest.
- Validate external data at the boundary; types vanish at runtime.
- Keep secrets in environment variables, never in client code.
