# Changelog

All notable changes to this branch are recorded here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/).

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
