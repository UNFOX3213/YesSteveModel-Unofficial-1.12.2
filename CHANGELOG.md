# Changelog

All notable changes to this branch are recorded here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/).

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
