# Eclipse plugin code pruner

A standalone Maven plugin for Tycho 5.0.4 `eclipse-plugin` projects. It uses JDT's
syntax AST parser and Tycho's source roots to remove unreachable Java types,
methods and fields from a selected source folder by conservative name matching.
No type resolution or dependency classpath is needed.
Java 25 or newer and Maven 3.9.12 or newer are required to build the plugin.

Build and install without building the Eclipse SDK:

```sh
mvn -f eclipse.platform.releng/maven-plugins/plugin-code-pruner/pom.xml clean install
```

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
are roots. References are followed transitively by **simple name**, including
fields, constructor calls and method references. A reference retains **all**
declarations with that name across the plugin, including every overload and
same-named members in unrelated classes. Shadowed names may retain extra code.
No caller types or overload signatures are resolved. Unreachable cycles are
removed. A kept type retains its members and nested types, and their dependencies.
If the selected folder contains all plugin sources, there are no Java entry points
unless `keepTypes` are supplied.

Constructors, abstract methods, methods annotated with `@Override`, common
`Object` contract methods, enum constants and annotation members are retained
when their containing type is reachable. Non-private instance methods of types
with an explicit superclass or interfaces are also retained conservatively.
This is intended for simple generated code, not precise inheritance analysis.

**Unused fields are removed regardless of their initializer by default.** This
includes generated arrays such as `cFileName$DIMS` and handles such as
`cAlternateFileName$ELEM_HANDLE`, along with dependencies used only by their
initializers. This is intentionally unsafe: removing an initializer can remove
side effects and exceptions, even when it calls a method outside the class.
Use `-Dclean.preserveFieldInitializers=true` (or
`<preserveFieldInitializers>true</preserveFieldInitializers>` in configuration) to
retain unused fields with potentially effectful initializers. With this opt-out,
literal values, `null`, and arrays containing only such values (including
nested arrays) can still be removed. Other constant expressions may be retained
because no bindings are resolved. Removing an unused array eliminates its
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

The selected folder must be inside a Tycho source root and the bundle project.
Symlinked or overlapping source roots and source exclusions are rejected.
The entire plugin must parse without syntax errors. Proposed sources are parsed
again in memory before any original is changed, including during a dry run.
Missing external types do not prevent analysis. This validation does **not**
detect compilation errors, dangling references or broken inheritance contracts.
Run the consumer's Tycho build and runtime tests afterward.

Source files are edited **in place**, and Java files with no remaining types are
deleted; non-Java files and sources outside the selected folder are not changed.
Use version control to review/revert modifications. Files are checked for
concurrent edits before applying the plan, but filesystem failures during writes
can still leave a partially applied plan.

`clean.sourceLevel` defaults to Tycho's `javacSource`, then the running JDK's
language level; configure it explicitly for BREE/toolchain builds.
`clean.encoding` defaults to `project.build.sourceEncoding`, then UTF-8.
Reactor dependencies do not need compiled output for this analysis.
