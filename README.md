# GotoSource

**English** | [Chinese](README.zh-CN.md)

> An IntelliJ IDEA plugin that redirects **Go to Declaration** and **Go to Implementation** to the matching workspace source code instead of decompiled jars.

---

## The Problem

When several Java projects or modules are open in the same IDEA window and project A depends on project B, `Ctrl+Click` on a class or method from B usually lands in **B's jar** inside the local Maven / Gradle repository — a decompiled class stub — instead of B's actual source code.

There are two reasons for this:

1. Reference resolution follows classpath order, and jars come before source modules.
2. Go to Implementation only searches the current project scope.

This plugin inserts a layer in between: **whenever a source file with the same fully qualified class name exists anywhere in the workspace, it jumps there** — regardless of whether the dependency version matches the source version.

## Features

| Action | Behavior |
| --- | --- |
| `Ctrl+Click` / `Ctrl+B` | Sources first: if the target resolves into a jar or compiled artifact, redirect to the matching class / method / field in the workspace sources of any open window |
| `Ctrl+Alt+B` / `Ctrl+Alt+Click` / gutter icon | Jump straight to the workspace implementation across dependency versions — the caller and the implementation do not need to depend on the same jar version |

Additional behavior:

- Members are matched by **fully qualified class name + erased method signature**, never by PSI inheritance, so a version skew between jar and sources does not matter;
- Both shortcuts search every project open in the IDE, the current window first — a declaration and an implementation are equally reachable from a sibling project, and source always wins over the jar;
- Several results open a list grouped by window: the window name is a header, not a selectable row, so the arrow keys and Enter always act on a target;
- A library checked out twice (nested in one project and opened as a window of its own) is listed for both windows: the two rows point at the same file and choosing one decides which window is raised;
- A single target jumps immediately; a target in another window brings that window to the front;
- A reference that already resolves into source is left to the platform, so `Ctrl+B` on a usage still opens the usages list;
- When no source is found, the native behavior runs unchanged;
- Every takeover is logged, per window, which makes troubleshooting straightforward.

## Compatibility

| Item | Value |
| --- | --- |
| IDE | IntelliJ IDEA 2023.1 (build 231) or later, no upper bound |
| Edition | Community and Ultimate (the bundled Java plugin is required) |
| Bytecode | Java 8 (class major version 52) |
| Language | Java only (Kotlin is not handled) |

## Installation

**From JetBrains Marketplace (recommended)**

Settings → Plugins → search for `GotoSource` → Install.

> The first Marketplace release is still pending review. Until it is approved, use the local file method below.

**From a local file**

```bash
./gradlew buildPlugin
# Output: build/distributions/goto-source-<version>.zip
```

Then go to Settings → Plugins → ⚙️ → Install Plugin from Disk, pick the zip above and restart the IDE.

## Building

JDK 17 or newer is required. By default the build reuses the JBR 21 bundled with your IDE; change `org.gradle.java.home` in `gradle.properties` to point at another JDK.

```bash
./gradlew buildPlugin        # build the distribution zip
./gradlew runIde             # launch a sandboxed IDE for debugging
./gradlew verifyPlugin       # run the Plugin Verifier against your local IDE
```

The compile SDK is controlled by `platformVersion` in `gradle.properties` (currently `2023.1.5`). Target bytecode is pinned to Java 8 via `options.release = 8`, so JDK APIs newer than 8 are rejected at compile time.

## Verifying It Works

A log entry is written every time the plugin takes over a navigation, and one line per window
during an implementation search. Grep for the plugin package:

```bash
grep "com.piper.gotosource" "$HOME/Library/Logs/JetBrains/IntelliJIdea<version>/idea.log" | tail -20
```

A single jump looks like this:

```
#com.piper.gotosource.ImplementationFinder - Go to Implementation, anchor com.acme.api.OrderService#find[String], FQCN com.acme.api.OrderService, windows [live, library]
#com.piper.gotosource.ImplementationFinder - window live: 1 target(s) via interface sources, 1 interface source copy/copies — find @ /repo/live/library/src/main/java/com/acme/impl/OrderServiceImpl.java
#com.piper.gotosource.ImplementationFinder - window library: 1 target(s) via interface sources, 1 interface source copy/copies — find @ /repo/live/library/src/main/java/com/acme/impl/OrderServiceImpl.java
#com.piper.gotosource.ImplementationFinder - Resolved 2 implementation target(s) of com.acme.api.OrderService across 2 window(s) — live: 1; library: 1
```

A declaration jump writes the same shape of lines under
`DeclarationRouter`:

```
#com.piper.gotosource.DeclarationRouter - Go to Declaration, member com.acme.api.OrderService#find[String], FQCN com.acme.api.OrderService, windows [live, library]
#com.piper.gotosource.DeclarationRouter - window live: 1 target(s), 1 source copy/copies — find @ /repo/live/library/src/main/java/com/acme/impl/OrderServiceImpl.java
#com.piper.gotosource.DeclarationRouter - Resolved 2 declaration target(s) of com.acme.api.OrderService across 2 window(s) — live: 1; library: 1
```

The per-window line is what to read when a window seems to be ignored: it tells whether that
window was searched at all, how many source copies it contains, and what was picked.

## How It Works

The plugin does two things: it registers one extension point and replaces one action.

| Mechanism | Role |
| --- | --- |
| Replacement of the `GotoDeclaration` and `GotoImplementation` actions | Searches and navigates on its own, keeping the native key bindings and menu placement; only an action can show a chooser instead of jumping immediately |
| `com.intellij.gotoDeclarationHandler` | Fallback for declaration navigation that does not start from the action: its result takes precedence over standard reference resolution, so a jump into the jar can still be redirected to the nearest source |

**Why Go to Declaration is also an action** — a `gotoDeclarationHandler` result is always followed by an immediate jump, so the per-window chooser cannot be shown from there. The handler stays registered, which keeps `Ctrl+Click` working on the paths that bypass the action, and it only takes over references into a jar; a reference that already resolves into source is left to the platform.

**Why Go to Implementation is not an extension point**: `definitionsScopedSearch` / `classInheritorsSearch` affect inheritance search globally — structure view, Find Usages, call hierarchy — and their results are additionally filtered by the platform's `acceptImplementationForReference` validation, which drops implementations whose super method comes from a different jar version. The plugin therefore declares the same action id with `overrides="true"` in `plugin.xml`.

**Cross-version matching** never relies on PSI inheritance: two copies of the same interface from different jar versions are different PSI objects, so the plugin matches on FQCN plus the erased method signature.

**Implementation search, in order, per window**:

1. every source copy of the interface (same FQCN) is used as a search root, each searched inside its own project scope;
2. the `XxxService -> XxxServiceImpl` naming convention, which also works when the interface source is missing from the workspace.

The two steps are resolved separately for every window, not once for the whole workspace: one window usually holds the interface source while another holds only the implementation, and letting the first successful window cancel the search in the others would hide implementations that are right there. Results are also deduplicated per window, so the same file reachable from two windows stays two rows — the jump raises a window, and that is the difference the user is choosing.

There is deliberately nothing behind these two. A word-in-text sweep over every open window was the slowest thing the plugin could do and it produced false positives; when neither step matches, the native action runs and lands on the jar — the third step of the order below.

**Scope**: every project open in this IDE process. `ProjectManager.getOpenProjects()` is read on each navigation and nothing is cached, so opening or closing a window is reflected by the very next jump.

| Order | Where | Example |
| --- | --- | --- |
| 1 | Sources in the current window | the project the shortcut was pressed in |
| 2 | Sources in the other open windows | another repository opened side by side |
| 3 | The jar | no source anywhere: the native action runs unchanged |

`Ctrl+Click`, `Ctrl+B` and `Ctrl+Alt+B` all follow that order.

**Navigation** (shared by both shortcuts): one target jumps directly, several open the same chooser grouped by window (headers are skipped by the arrow keys, and the module of each target is shown in grey), none falls back to the native action. A jump into another window raises that window.

Main flow for declarations (`SourceDeclarationAction`, Ctrl+Click / Ctrl+B):

1. Walk up from the element at the caret, calling `resolve()` level by level (at most 15 levels), accepting only `PsiClass` / `PsiMethod` / `PsiField`;
2. The target must live in a `PsiCompiledFile` — that is, it must come from a jar or compiled output. Elements already in source are left alone, so `Ctrl+B` on a usage still opens the usages list;
3. Take the fully qualified name of the containing class and look for source classes with the same name in **every open window**;
4. Map the member onto each source class using its erased signature (falling back to the class); one window jumps, several open the grouped chooser, none hands the navigation back to the platform.

Main flow for implementations (`SourceImplementationAction`): resolve the declaration at the caret (including the gutter-icon case) → `ImplementationFinder` runs the strategies above → navigate.

Both flows run inside a `ReadAction` and silently give up when the index is not ready — they never throw.

## Known Limitations

- **Matching is by fully qualified name only; versions are not checked.** That is the whole point (a 1.0 jar can jump to 1.2 sources), but when an API has been removed the plugin silently degrades to navigating to the class;
- Method signatures are compared using **simple type names**, so `java.util.Date` and `java.sql.Date` could theoretically collide. The "give up when ambiguous" rule is the only guard;
- Generic parameters are collapsed to `T`, so overloads that differ only in generic positions may be mismatched;
- Two IDE processes do not see each other: only windows of the same IDE instance are searched. Two separate processes have separate `ProjectManager`s;
- **A container directory opened as a single window**: its sub-projects have no source root, so the class index is empty and native `Ctrl+N` cannot see them either. Declarations still resolve through the file name index fallback, but implementations need real source roots — see the next section;

## When the Window Is a Plain Folder

Opening a directory with `File → Open` (for example `live/`, which holds nine independent Maven projects that were never imported) only creates a content root. IDEA does **not** mark the sub-folders as source roots, so the class index stays empty: `Ctrl+N` finds nothing and `JavaPsiFacade.findClass` returns `null`.

The plugin handles this with two lookups:

| Lookup | Works when | Cost |
| --- | --- | --- |
| Class index, `JavaPsiFacade.findClasses` | the tree has source roots or imported modules | none |
| File name index + PSI parse | the first lookup is empty: finds `Xxx.java` by simple name, then compares fully qualified names per class | one file name query |

When the fallback is used, the log says:

```
GotoSource: <FQCN> was resolved through the file name index, the project has no source root
```

That line means navigation works but native features such as `Ctrl+N` are still degraded. The one-step fix is to right-click the root folder → **Mark Directory as → Sources Root** (covers the whole tree at once, much faster than importing nine Maven projects); after that every lookup takes the fast indexed path.

Go to Implementation depends on the inheritance index, which a file name index cannot replace: without source roots, cross-file `implements` / `extends` resolution is unreliable. Mark the sources as a source root first.

Kotlin is not handled.

## License

[Apache License 2.0](LICENSE)
