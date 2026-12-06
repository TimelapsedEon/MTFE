# NeoForge 1.21.1 Mod Template

A clean, buildable starting point for Minecraft Java Edition 1.21.1 mods under the `TimelapsedEon` GitHub account.

The template uses Java 21, NeoForge, ModDevGradle, Gradle Wrapper, Parchment mappings, JUnit 5, and GitHub Actions. Every push and pull request is compiled and tested; successful workflow runs provide the built JAR as a downloadable artifact.

## Start a new mod

1. On GitHub, select **Use this template** and create a new repository. Do not create a conventional fork.
2. Clone the new repository.
3. Replace the template identity everywhere:

   | Template value | Replace with |
   | --- | --- |
   | `mod_template` | Lowercase mod ID using letters, numbers, and underscores |
   | `Mod Template` | Human-readable mod name |
   | `ModTemplate` | Main Java class name |
   | `com.timelapsedeon.modtemplate` | Unique Java package and Gradle group |
   | `com/timelapsedeon/modtemplate` | Matching Java source directory |
   | Template description, version, authors, and license | Values for the new mod |

4. Update this README for the actual project.
5. Run the build:

   ```bash
   ./gradlew build
   ```

The distributable JAR is written to `build/libs/`.

On Windows, use `gradlew.bat build`.

## Important files

- `gradle.properties` - Minecraft, NeoForge, mappings, and mod metadata
- `build.gradle` - build logic, run configurations, dependencies, tests, and metadata generation
- `src/main/java` - Java source
- `src/main/resources` - assets and data files
- `src/main/templates/META-INF/neoforge.mods.toml` - generated NeoForge metadata template
- `.github/workflows/build.yml` - continuous integration and downloadable JAR artifacts
- `AGENTS.md` - engineering guidance for Codex and other coding agents

## Development runs

The Gradle project provides `runClient`, `runServer`, `runGameTestServer`, and `runData` configurations. IDEs that import Gradle projects can generate equivalent run configurations.

The first Gradle import downloads Minecraft, NeoForge, mappings, and development dependencies. This can take several minutes.

## Dependencies

Add normal Maven repositories under `repositories` and dependencies under `dependencies` in `build.gradle`. Use `localRuntime` for optional mods needed only while testing.

## Licensing

`mod_license` defaults to `All Rights Reserved`. Choose the intended license before publishing a new mod. `TEMPLATE_LICENSE.txt` covers the upstream NeoForged MDK template files.

## References

- [NeoForge 1.21.1 documentation](https://docs.neoforged.net/docs/1.21.1/gettingstarted/)
- [Official 1.21.1 ModDevGradle MDK](https://github.com/NeoForgeMDKs/MDK-1.21.1-ModDevGradle)
- [NeoForge project versions](https://projects.neoforged.net/neoforged/neoforge)
