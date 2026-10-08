# Changelog

All notable changes to this branch are recorded here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/).

## [1.0.4] - 2026-10-08

### Fixed

- **Models carrying `anti_parse_dummy_*` bones could not be loaded at all.** `YsmV3Parser.parseModels`
  reads five per-bone flags and asserted that the first four are `0` - a rule inferred from the models
  available when the parser was written. Newer exports append empty helper bones named
  `anti_parse_dummy_NN`, which carry no geometry and exist to trip up third-party parsers, and those set
  the first flag to `1`. The assertion therefore rejected the whole model with
  `bone flag 1: expected 0 but got 1` even though its geometry was intact. None of the five flags gates
  any extra data and the mod never reads them, so they are now consumed and ignored. Verified on the
  three models that reproduced it - `jkkanami.ysm`, `tsukivelpro.ysm` and `xitong.ysm`, carrying 45 / 135
  / 45 such bones with a `[1,0,0,0,0]` pattern on every one - all of which now decode completely, and by
  a sweep of **906** model files that still parses the same **735** v3 files as before.

### Changed

- README, both languages: the no-client-mod change is now recorded as **confirmed in game** - a client
  that does not have the mod can join a server that runs it.

## [1.0.3] - 2026-10-03

### Added

- **Native support for 1.2.0 (`spec 2`) folder models.** `config/ysmu/custom/` accepts two directory
  layouts: 1.1.4 keeps `main.json` / `arm.json` / textures / animations at the top level, while 1.2.0
  keeps only `ysm.json` there and puts the content in `models/`, `animations/` and `textures/`. Only
  the 1.1.4 layout was recognised, so a 1.2.0 model never reached the model list at all and the model
  screen offered its "repair" button for it. `FolderFormat` now reads either layout, and merges the
  1.2.0 manifest metadata (name, authors, tips, licence, `height_scale`, `width_scale`,
  `extra_animation_names`) into the geometry's `description` **in memory** - the same merge the repair
  button performs, except that it never touches the disk. That matters, because the repair flattens the
  folder and drops `avatar/*.png`, `sounds/`, the `tac` / `carryon` animations and the original
  `ysm.json`; loading the layout natively keeps every file.
- **Local models survive a server sync again.** Joining a server clears the client registries, after
  which only the models the server sends come back - so anything under `config/ysmu/custom/` became
  unusable and invisible, including in single-player. A new `LocalModelLoader` re-registers those
  models, skips any id the server has already sent, and repeats that after every later sync.
- **Servers no longer reject clients that do not have the mod.** Registering a network channel makes
  Forge treat a mod as a "network mod" and require it on the other side, so a client without it was
  disconnected during the handshake with `Requires version 1.0.1 but mod is not found on client.` That
  message is produced by `NetworkModHolder$DefaultNetworkChecker`, and a `@NetworkCheckHandler` on the
  mod class replaces that checker. Nothing else about the protocol changed.

### Fixed

- **1.2.0 folder models were not recognised at all** - see the entry above. The user-visible symptom
  was a model that could not be selected without first running the destructive "repair".
- **Folder models that ship more than one texture could pick the wrong one.** `ServerModelInfo`
  returns the *first* entry of the texture set, and `FolderFormat` built that set as a `HashMap`, so
  the choice followed hash order. A model carrying both `skin.png` (the real skin) and `texture.png`
  therefore rendered with the wrong image over most of its surface. The map is now ordered, and the
  texture named by `ysm.json -> files.player.texture[0].uv` is placed first. The same class of bug was
  fixed for `.ysm` packages in 1.0.1 (`YsmFormat` / `EncryptTools`) but `FolderFormat` was missed.
- **A nested directory under `config/ysmu/custom/` crashed the server during `preInit`.** The model
  scan rebuilt each directory's path from its name, so a directory one level deeper resolved to a path
  that does not exist and `FileUtils.listFiles` threw
  `IllegalArgumentException: Parameter 'directory' is not a directory`. Every directory is now read
  through its own path, and the model id comes from its path relative to `custom/`.

### Changed

- Build: `RemapTool` now rewrites only the mappings a class actually contains - demanding all of them
  in every class made the table impossible to extend. Compile-only Forge stubs were added for the
  recompiled mod class, the packaging step strips `net/minecraftforge/**` stubs, and it fails the
  build if any stub survives. That leak was caught while developing this change and never shipped: a
  leaked `NetworkRegistry` stub returns `null` from `newSimpleChannel`, and `PacketHandler`
  initialises its channel from exactly that call, so a released jar would have crashed on load.
- The jar deliberately still reports `mod_version 1.0.1`; only the release number moves on.

## [1.0.2] - 2026-09-22

### Added

- **Support for model-embedded `animation_controllers`.** New-format `.ysm` models drive their
  locomotion from a Bedrock-style state machine and keep the real clips under custom (often
  non-English) names, leaving `walk` / `run` / `idle` as empty shells. The 1.12.2 port only triggers
  on the 19 standard names hard-coded in `AnimationRegister`, so such models played those empty shells
  and showed no movement at all for any state whose clip lives under a custom name. `YsmV3Parser` now translates the state machine into
  "standard name -> actual animation" aliases while parsing, and copies the real clip into an empty
  standard slot: the initial state maps to `idle`, and a transition whose condition positively
  mentions `ctrl.X` maps `X` to the target state's first animation. Negated conditions such as
  `!ctrl.walk` are ignored, and `ctrl.sneak` does not match `ctrl.sneaking`. A slot that already
  carries bones is never overwritten and a model without a controller returns its bytes untouched,
  so existing models are unaffected. The alias table covers all 19 names that `AnimationRegister`
  registers - the locomotion set plus `death`, `sleep`, `attacked`, `swim_stand`, `elytra_fly` and the
  riding names - so clips kept under custom names for those states are recovered as well. Only the
  parser changed - it is free of Minecraft types, so it can be recompiled and remapped without
  stubbing the client model classes.

### Fixed

- **No movement animation on models that use `animation_controllers`** (e.g. `亚托莉.ysm`), the
  user-visible symptom of the entry above. Verified on gson 2.8.0, the version the game ships and
  the one `tools/build/build.ps1` compiles against: for that model `walk` / `run` / `idle` go from
  0/0/0 bones to 55/49/65, matching the source clips, and all 19 models across both modpacks
  produce output identical to the pre-change baseline. Confirmed in game with the model renamed to a
  pure-ASCII file name (`yatuoli.ysm`): walking, running and idling all animate correctly.

## [1.0.1] - 2026-09-21

### Added

- **YSGP v3 (new encrypted `.ysm` format) support**, with all three binary layouts implemented:
  `legacyV1` (`format < 4`), `legacyV15` (`4-15`) and `modern` (`> 15`). The decryption chain lives in
  `com.fox.ysmu.ysm`: modified CityHash64 verification, modified ChaCha20 re-keyed per chunk,
  MT19937-64 XOR, and a modified Zstandard frame.
- Vendored pure-Java **WebP (VP8L)** decoder (`net.burningtnt.webp`, SimpleWEBP, Apache-2.0) and
  `io.airlift:aircompressor` for Zstandard.
- `tools/build/` - a Gradle-free rebuild script with an MCP -> SRG remap check. The pinned
  RetroFuturaGradle no longer exists, so this is currently the only way to produce a jar.

### Fixed

- **Corrupted head pose with an OptiFine shader enabled** (the head sinking into the chest).
  `CustomPlayerModel` added the player's look rotation to the head bone with `+=`, while
  `AnimationProcessor.tickAnimation` short-circuits when `seekTime` is unchanged - and OptiFine
  drawing entities a second time to fill its shadow map produces exactly that. Body and limbs were
  unaffected because nothing is written on the second draw; the head received the pitch and yaw
  twice. The look rotation is now recomputed from the un-modified animated pose on every draw, so any
  number of draws gives the same result. Note that the first attempt guarded `tickAnimation` instead,
  which is tick-driven and never reached by the render passes, so it could not have worked.
- **Models rendering untextured ("white model")** - three separate causes: the default texture was
  picked from a `HashMap`, invalid texture names aborted texture registration for the whole model, and
  WebP textures could not be read by Java 8's `ImageIO`.
- **Jackson classpath crash** during `preInit`: 17 geckolib POJOs migrated from Jackson to Gson.

### Changed

- Texture maps in `YsmFormat` / `EncryptTools` are order-preserving (`LinkedHashMap`), so the default
  texture follows file order instead of hash order.
- `.gitignore`: `build` anchored to the repository root so `tools/build/` is tracked, with exceptions
  for the build tool's `*.txt` configuration files.

## [1.0.0] - 2023-09-15

### Added
- This is a default template changelog that follows the [KeepAChangelog Convention](https://keepachangelog.com/en/1.1.0/)
