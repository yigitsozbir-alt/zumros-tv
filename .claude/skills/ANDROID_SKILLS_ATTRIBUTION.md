# Third-party notice: Android Skills

Every skill directory in `.claude/skills/` is an unmodified copy of the
**Android Skills** collection. This file and `LICENSE-android-skills` are the
only files here that ZUMROS TV adds.

| | |
|---|---|
| Project | Android Skills |
| Source | https://github.com/rcosteira79/android-skills |
| Author | Ricardo Costeira |
| License | MIT. Full text in [`LICENSE-android-skills`](LICENSE-android-skills), copied verbatim from the upstream `LICENSE` |
| Version | 5.9.0 (from `plugins/android-skills/.claude-plugin/plugin.json`) |
| Upstream commit | `fa39ae26f224fac45b32280f66ac839ae57b4c64` (2026-11-10) |
| Upstream path | `plugins/android-skills/skills/` |
| Installed | 2026-12-08, as project skills, not as a Claude Code plugin |
| Modifications | None. Files are byte-identical to the upstream commit above |

## Installed skills (21)

| Skill | Files |
|---|---|
| `android-data-layer` | `SKILL.md` |
| `android-debugging` | `SKILL.md` |
| `android-dev` | `SKILL.md` |
| `android-gradle-logic` | `SKILL.md` |
| `android-retrofit` | `SKILL.md` |
| `android-source-search` | `SKILL.md` |
| `android-testing` | `SKILL.md` |
| `android-ux` | `SKILL.md` |
| `coil-compose` | `SKILL.md` |
| `compose` | `SKILL.md` + 19 files in `references/` |
| `datastore` | `SKILL.md` |
| `gradle-build-performance` | `SKILL.md` |
| `kmp-boundaries` | `SKILL.md` + `references/ios-interop.md` |
| `kmp-ktor` | `SKILL.md` |
| `koin` | `SKILL.md` |
| `kotlin-coroutines` | `SKILL.md` |
| `kotlin-flows` | `SKILL.md` |
| `modularization` | `SKILL.md` |
| `paging` | `SKILL.md` |
| `pdf-annotations` | `SKILL.md` |
| `rxjava-migration` | `SKILL.md` + `migration-map.md` |

## Upstream attribution

Reproduced from the upstream README's "Attribution" section:

> These skills are my own work — most written from scratch, then sharpened over
> many audit passes. Where one drew inspiration, adapted a specific section, or
> (only in `compose`'s case) started from an existing skill, the credit is
> below. Anything not listed is fully original.

| Skill(s) | Inspiration / adapted material |
|---|---|
| `android-dev`, `kmp-ktor`, `datastore`, `paging`, `koin` | [compose-skill (Meet-Miyani)](https://github.com/Meet-Miyani/compose-skill) |
| `android-retrofit`, `coil-compose`, `rxjava-migration`, `android-gradle-logic`, `gradle-build-performance` | [awesome-android-agent-skills](https://github.com/new-silvermoon/awesome-android-agent-skills) |
| `android-data-layer` | [awesome-android-agent-skills](https://github.com/new-silvermoon/awesome-android-agent-skills); Room KMP section from [compose-skill (Meet-Miyani)](https://github.com/Meet-Miyani/compose-skill) |
| `kotlin-coroutines` | [awesome-android-agent-skills](https://github.com/new-silvermoon/awesome-android-agent-skills) + [chrisbanes/skills](https://github.com/chrisbanes/skills) |
| `android-testing`, `kotlin-flows` | [chrisbanes/skills](https://github.com/chrisbanes/skills) |
| `kmp-boundaries` | [chrisbanes/skills](https://github.com/chrisbanes/skills); iOS Swift interop from [compose-skill (Meet-Miyani)](https://github.com/Meet-Miyani/compose-skill) |
| `android-ux` | [material-3-skill](https://github.com/hamen/material-3-skill) |
| `compose` | forked from [aldefy/compose-skill](https://github.com/aldefy/compose-skill), then rebased on live source verification, with patterns from [chrisbanes/skills](https://github.com/chrisbanes/skills), [skydoves/compose-performance-skills](https://github.com/skydoves/compose-performance-skills), and [compose_skill (hamen)](https://github.com/hamen/compose_skill) |

## Updating

Don't edit the vendored skill files. Put project rules in `/CLAUDE.md`. To
move to a newer upstream release:

```bash
git clone --depth 1 https://github.com/rcosteira79/android-skills.git /tmp/android-skills
# Remove the old skill directories, keeping this notice and the license:
find .claude/skills -mindepth 1 -maxdepth 1 -type d -exec rm -rf {} +
cp -R /tmp/android-skills/plugins/android-skills/skills/. .claude/skills/
cp /tmp/android-skills/LICENSE .claude/skills/LICENSE-android-skills
diff -r /tmp/android-skills/plugins/android-skills/skills .claude/skills \
  -x LICENSE-android-skills -x ANDROID_SKILLS_ATTRIBUTION.md   # expect no output
```

Then update the version, commit and skill table above. Re-read the README's
Attribution section and the LICENSE for changes.
