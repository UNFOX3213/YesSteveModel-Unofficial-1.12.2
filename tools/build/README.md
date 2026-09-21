# tools/build — rebuilding the jar without Gradle

The committed Gradle setup no longer runs: the pinned **RetroFuturaGradle 1.3.35** has been removed
from the GTNH repository, and the versions that remain are built for **Java 25 (class major 69)**,
which Gradle 8.7 cannot process. Restoring a normal build means bumping RFG and migrating to its
new API.

Until then, this directory does a **targeted rebuild**: take an already-published jar as the base,
recompile the classes that live entirely in this repository, and write them back.

```powershell
./build.ps1 -JdkHome 'C:\jdk-17' -LibsDir 'C:\Users\me\.minecraft\libraries'
```

If script execution is disabled on your system (the default on many Windows installs), run it through
an explicit bypass instead:

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File tools/build/build.ps1 `
    -JdkHome 'C:\jdk-17' -LibsDir 'C:\Users\me\.minecraft\libraries'
```

Both arguments are optional if `JAVA17_HOME` / `MINECRAFT_LIBRARIES` are set, or if the JDK and
Minecraft libraries sit in the usual places. The output defaults to
`build/Yes-Steve-Model-Unofficial-1.0.1-v3.jar`.

`LibsDir` must be a Minecraft 1.12.2 `libraries` directory containing the versions the code
actually uses: guava 21.0, commons-lang3 3.5, jsr305 3.0.2, fastutil 7.1.0, gson 2.8.0,
commons-io 2.5 and log4j-api 2.8.1. Nothing is downloaded.

## Why the SRG remapping step exists

This is the part that is easy to get wrong, and it is worth understanding before changing anything.

The jar this project ships is **remapped**: every Minecraft method it calls appears under its SRG
name, e.g. `Minecraft.func_71410_x()` and `Minecraft.func_147113_T()` rather than
`getMinecraft()` / `isGamePaused()`.

The sources here are written against **MCP names**, so a class recompiled against the stubs in
`stubs/` comes out calling the MCP names. Written into the jar as-is, it links fine at build time
and then dies at runtime with `NoSuchMethodError`. That is not a hypothetical: the first build of
the shader fix called `Minecraft.isGamePaused()` and crashed the game on startup.

So after compiling, the script asks `RemapTool check` which classes still contain MCP-shaped
Minecraft references, rewrites them using `srg-map.txt`, and **fails the build if any remain**.
To find the SRG name the jar already uses, read it off any remapped class in the base jar:

```powershell
javap -c -p -cp dist/Yes-Steve-Model-Unofficial-1.0.1-v3.jar `
      com.fox.ysmu.geckolib3.model.AnimatedGeoModel
```

## Files

| File | Purpose |
|---|---|
| `build.ps1` | The whole rebuild: unpack, compile, remap, check, package |
| `classes.txt` | What to recompile, relative to `src/main/java` |
| `srg-map.txt` | MCP name → SRG name for Minecraft methods that survive recompilation |
| `remove.txt` | Classes that must not be in the built jar even though the base jar has them |
| `RemapTool.java` | `check` (find MCP-shaped references) and `remap` (rewrite them) |
| `stubs/` | Compile-only stand-ins for MCP-named types. Never packaged |
| `downlevel/` | Java 8 down-levelled copies of sources that use modern syntax |

### classes.txt

```
path            compile the repository source as-is
path=other      compile the down-levelled copy at tools/build/<other> instead
dir:path        compile every .java under that directory
```

### stubs/

Only what the listed classes actually need: `net.minecraft.client.Minecraft`,
`net.minecraft.entity.player.EntityPlayer`, `net.minecraft.util.ResourceLocation` and the JetBrains
annotations (`org.jetbrains.annotations`), which Minecraft 1.12.2 does not ship. They are excluded
from the jar and the script fails if they ever leak into it.

### downlevel/

The repository is written for **Jabel** (`gradle.properties`: `use_modern_java_syntax = true`), i.e.
modern syntax compiled down to a major-52 class file. A plain `javac --release 8` cannot parse
`instanceof` patterns at all, so `CustomPlayerModel.java` is kept here as a copy that is identical
except for that one construct rewritten as `instanceof` + cast, which produces the same bytecode.

`downlevel/SOURCE.sha256` records the hash of the repository file the copy was made from; the script
warns when the two drift apart.

## Known limits

- Only classes listed in `classes.txt` are rebuilt. Anything that needs MCP types beyond `stubs/`
  cannot be compiled here and has to be changed with a working Gradle setup.
- The build is **bootstrapped from `dist/`**: the base jar is both an input and an output. That is
  fine while changes stay inside `classes.txt`, but it is not a from-scratch build.
- The jar is not byte-reproducible: entry timestamps differ, so the SHA-256 changes between runs
  even when every file inside is identical.
