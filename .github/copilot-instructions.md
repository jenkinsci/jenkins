# Jenkins core

Jenkins core is used by thousands of plugins, including proprietary ones we cannot check. Compatibility and security matter more than elegance.

## Review focus

- Only comment on problems the pull request introduces or makes worse, and explain how they can occur.
- Do not comment on formatting, import order or other style. Checkstyle, Spotless, ESLint, Prettier and Stylelint cover that.
- Do not suggest unrelated refactorings or cleanups, diffs should stay minimal.

## Compatibility

- Flag removed, renamed or changed `public` and `protected` classes, methods, fields and constructors, unless they are `@Restricted`. Deprecate them instead.
- New public API needs `@since TODO` in its Javadoc, or `@Restricted(NoExternalUse.class)` if plugins should not use it. The literal `TODO` is correct, it is replaced after the release.
- New deprecations use `@Deprecated(since = "TODO")`, with `forRemoval = true` if applicable.
- New abstract methods on existing extension points break plugins, they need a default implementation.
- Configuration is persisted as XML using XStream. Renamed, removed or retyped fields of persisted classes need a migration, usually in `readResolve`. Field initializers and constructors do not run when loading existing data.

## Security

- Web methods (`doXyz`) which change state or have side effects need `@POST` or `@RequirePOST`, and a permission check.
- `doCheckXyz`, `doFillXyzItems` and `doTestXyz` methods need a permission check if they expose data, access credentials, files or the network.
- Getters can be reachable by URL through Stapler. Flag public getters which expose objects without a permission check.
- Jelly views need `<?jelly escape-by-default='true'?>`. Flag unescaped output of user-controlled values, for example through `<j:out>`.
- Do not add inline JavaScript, inline event handlers or `eval`, they violate the Content Security Policy.
- Secrets are stored as `hudson.util.Secret`, and must not be logged or returned to the browser in plain text.
- Code running on agents is not trusted. Callables sent from an agent to the controller need a strict role check and validated input.

## Implementation

- Look for deadlocks, races and slow work while holding the `Queue` lock or other global locks.
- Flag loading all builds of a job, or iterating over all items, in code which runs on page loads.
- Read Jenkins properties using `jenkins.util.SystemProperties`, not `System.getProperty`.
- New user-visible text belongs in `.properties` files. Only English is required, do not ask for translations.

## Tests

- Bug fixes should have a test which fails without the fix. Ask for one if it is missing and feasible.
- Use JUnit 5. Tests which need a running Jenkins belong in the `test` module, others next to the code they test.
