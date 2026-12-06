# Eclipse plugin code pruner

A standalone Maven plugin for Tycho 5.0.4 `eclipse-plugin` projects. It uses JDT's
binding-resolving AST parser and Tycho's resolved bundle classpath and source roots
to remove unreachable Java types, methods and fields from a selected source folder.
Java 25 or newer and Maven 3.9.12 or newer are required to build the plugin.

Build and install without building the Eclipse SDK:

```sh
mvn -f eclipse.platform.releng/maven-plugins/plugin-code-pruner/pom.xml clean install
```

The Tycho integration tests are disabled by default; enable them with
`-Dinvoker.skipInstallation=false -Dinvoker.skipInvocation=false` on `verify`.

Configure the plugin in the **consumer bundle's** POM:

```xml
<plugin>
  <groupId>org.eclipse.platform</groupId>
  <artifactId>code-cleaner-maven-plugin</artifactId>
  <version>1.0.0-SNAPSHOT</version>
  <configuration>
    <sourceFolder>vendor</sourceFolder>
    <dryRun>true</dryRun>
    <sourceLevel>21</sourceLevel>
    <keepTypes>
      <keepType>com.example.vendor.ReflectiveEntryPoint</keepType>
    </keepTypes>
  </configuration>
  <executions>
    <execution>
      <goals>
        <goal>remove-unused-code</goal>
      </goals>
    </execution>
  </executions>
</plugin>
```

The default phase is `process-sources`, after Tycho resolves the target platform
and before compilation. Run `mvn process-sources` to inspect the dry-run log.
After reviewing it, use `mvn process-sources -Dclean.dryRun=false` to apply changes
(omit the explicit `<dryRun>true</dryRun>` configuration to allow the CLI override).
The goal can also be invoked directly:

```sh
mvn org.eclipse.platform:code-cleaner-maven-plugin:1.0.0-SNAPSHOT:remove-unused-code \
  -Dclean.sourceFolder=vendor -Dclean.sourceLevel=21
```

## Reachability and safety

All declarations in the plugin's other source folders, and explicit `keepTypes`,
are roots. References are followed transitively by **binding identity**, including
overloads, fields, constructor calls and method references. Unreachable cycles are
removed. A kept type retains its members and nested types, and their dependencies.
If the selected folder contains all plugin sources, there are no Java entry points
unless `keepTypes` are supplied.

Constructors, abstract/overriding methods, enum constants and annotation members
are retained when their containing type is reachable.

**Unused fields are removed regardless of their initializer by default.** This
includes generated arrays such as `cFileName$DIMS` and handles such as
`cAlternateFileName$ELEM_HANDLE`, along with dependencies used only by their
initializers. This is intentionally unsafe: removing an initializer can remove
side effects and exceptions, even when it calls a method outside the class.
Use `-Dclean.preserveFieldInitializers=true` (or
`<preserveFieldInitializers>true</preserveFieldInitializers>` in configuration) to
retain unused fields with potentially effectful initializers. With this opt-out,
compile-time constants, `null`, and arrays containing only such values (including
nested arrays) can still be removed. Removing an unused array eliminates its
allocation; allocation failures such as `OutOfMemoryError` are not preserved.
Initializers and anonymous/local classes are analyzed but not pruned individually.
Dispatch contracts are conservatively preserved, but field initialization side
effects are preserved only with the opt-out described above. This is declaration
reachability, not control-flow optimization. References from
unmodified imports outside the selected folder are also retained. Imports of
removed declarations in modified files are removed.

**Only Java references are roots.** Exported packages, `Bundle-Activator`,
`plugin.xml`, declarative-services XML, reflection, serialization and JNI are not
automatically considered. Supply `keepTypes` for those entry points and review
the dry run before modifying sources. This tool cannot prove the absence of
dynamic use or preserve binary compatibility for other bundles automatically.

The selected folder must be within a declared Tycho source root, either as a
project-relative location or as an absolute physical path, including an external
linked source folder. Eclipse linked resources in `.project` are resolved for both source
roots and the selected folder, including nested folder links and linked Java
files. Use either the link's project-relative name, such as `vendor` or
`vendor/lib`, or its absolute physical path in `sourceFolder`.
Absolute `<location>`, file `<locationURI>`, `PROJECT_LOC`,
`PARENT-n-PROJECT_LOC` and custom variables are resolved by Tycho's Eclipse
project model. Missing or unresolved locations fail before any edits.

**Linked sources are modified at their physical locations**, which may be shared
with other projects. The log lists selected physical locations, including during
a dry run. Review these paths before disabling dry-run mode. Links outside
declared source roots are not analyzed. Projects without `.project` retain normal
filesystem behavior.

Filesystem symlinks and source exclusions remain unsupported. Duplicate or
overlapping resolved locations are consolidated; nested linked folders shadowing
existing physical directories are rejected. DTDs in `.project` are rejected.
The entire plugin must parse without compilation errors using the resolved
classpath. For binding resolution, all source files are staged under their
declared package paths; files with the same package and filename are rejected.
Proposed sources are staged and parsed again before any original is changed,
including during a dry run. Run the consumer's Tycho build and runtime tests
afterward.

Source files are edited **in place**, and Java files with no remaining types are
deleted; non-Java files and sources outside the selected folder are not changed.
Use version control to review/revert modifications. Files are checked for
concurrent edits before applying the plan, but filesystem failures during writes
can still leave a partially applied plan.

`clean.sourceLevel` defaults to Tycho's `javacSource`, then the running JDK's
language level; configure it explicitly for BREE/toolchain builds.
`clean.encoding` defaults to `project.build.sourceEncoding`, then UTF-8.
The running JDK supplies JDT's system library; use the consumer's intended JDK.
Reactor dependencies must already have compiled output available to JDT; prefer
`mvn verify` over `process-sources` when building dependent bundles together.
