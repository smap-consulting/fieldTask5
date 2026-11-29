---
name: ODK Collect Merge Helper
description: This skill should be used when the user asks to "merge upstream ODK", "sync with ODK Collect", "merge ODK changes", "resolve merge conflicts", "integrate upstream", or discusses merging changes from the upstream ODK Collect repository into FieldTask5.
version: 0.1.0
---

# ODK Collect Merge Helper

Assists with merging upstream ODK Collect changes into the FieldTask5 fork while preserving smap customizations.

## Key Challenges

ODK Collect upstream changes often include:
- **Java→Kotlin rewrites** - entire files converted
- **Module restructuring** - files moved between modules
- **Design pattern changes** - single files split into MVVM/Repository patterns
- **Style changes** - formatting, naming conventions
- **Functional changes** - actual behavior modifications

## Merge Workflow

### Phase 1: Pre-Merge Analysis

Before merging, identify smap customizations in affected files:

```bash
# Find all smap markers in a file
grep -n "// smap\|// Smap\|/\* smap\|<!-- smap" path/to/file

# Count smap customizations per file
grep -l "smap" collect_app/src/main/java/org/odk/ | head -20
```

Key smap locations to always check:
- `collect_app/src/main/java/au/smap/fieldTask/` (92 smap-specific files)
- `collect_app/src/smap/res/` (smap resources)
- Files with `// smap` inline comments in `org/odk/collect/`

### Phase 2: Merge Strategy by Change Type

#### Java→Kotlin Conversions

1. **Extract smap customizations** from old Java file
2. **Apply base conversion** from upstream
3. **Re-apply smap customizations** in Kotlin syntax

Example conversion:
```java
// Before (Java with smap)
boolean forceToken = settings.getBoolean(ProjectKeys.KEY_SMAP_FORCE_TOKEN); // smap
```
```kotlin
// After (Kotlin with smap)
val forceToken = settings.getBoolean(ProjectKeys.KEY_SMAP_FORCE_TOKEN) // smap
```

#### File Relocations

1. **Track the move** - find new location in upstream
2. **Check both locations** for smap markers
3. **Merge smap code** into new location
4. **Update imports** in all referencing files

Common relocation patterns:
- `collect_app/` → feature modules like `forms/`, `geo/`, `entities/`
- Single Activity → Activity + ViewModel + Repository

#### Multi-File Refactors

When upstream splits one file into many:
1. **Map smap functions** to their new homes
2. **Check for interface changes** that break smap code
3. **Update smap imports/dependencies**

### Phase 3: Smap Marker Preservation

Always preserve comment markers:
- `// smap` - single line
- `// smap - <description>` - block start
- `/* smap */` - multi-line blocks
- `<!-- smap -->` - XML resources

When adding new smap code during merge:
```kotlin
// smap - added for token auth compatibility
val tokenEnabled = settings.getBoolean(ProjectKeys.KEY_SMAP_USE_TOKEN)
```

### Phase 4: Post-Merge Validation

```bash
# Verify all smap markers survived
grep -r "// smap" collect_app/src/main/java/org/odk/ | wc -l

# Build to check for compile errors
./gradlew assembleStandardDebug

# Run smap-specific tests
./gradlew testStandardDebugUnitTest --tests "au.smap.fieldTask.*"
```

#### Runtime Testing

A clean build does **not** guarantee correct behavior. After merging, manually exercise smap-specific features, especially those involving:
- Map interactions (GeoCompound, GeoTrace, GeoShape)
- Task workflow (download → accept → complete → upload)
- Authentication flows

## Known Pitfalls

### Kotlin Data Class Constructor Reordering (Java callers)

When upstream reorders parameters in a Kotlin data class, **Java callers using positional args compile cleanly but silently pass wrong values**. No compile error, no warning — especially dangerous with boolean params.

**Real example (v2026.1.0 merge):** `LineDescription` had `draggable` at position 3 in the old API. Upstream moved it to position 4 (after `highlightLastPoint`). `GeoCompoundActivity.java` called `new LineDescription(points, null, null, true, false)` — previously `draggable=true`, after the merge `draggable=false`. This created a `StaticPolyLineFeature` instead of `DynamicPolyLineFeature`, so `appendPointToPolyLine` silently did nothing, causing a crash at `getPolyPoints().size() - 1 = -1`.

**After each merge:** Search Java files for positional Kotlin data class construction and verify parameter order:
```bash
# Find Java instantiations of key Kotlin data classes
grep -rn "new LineDescription\|new MarkerDescription\|new MarkerIconDescription" --include="*.java"
```

### Whole-file Rewrites Drop Smap Code Without a Conflict

When upstream rewrites or moves a file (Java→Kotlin, rename, split), git has nothing to conflict on,
so `// smap` blocks vanish silently. Comments do not protect them; tests do.

**Real example (v2026.2/v2026.4 merges):** `InstanceServerUploader.java` became
`OpenRosaServerInstanceUploader.kt` and lost smap's `/submission/{updateid}` suffix. Completing a task
that updates an existing record then created a duplicate record on the server.

**After each merge:**
- For every file upstream deleted or renamed, grep the old version for smap markers
  (`git show <old-rev>:<path> | grep -n smap`) and check each one exists in the new file.
- Run `SmapUpdateSubmissionUrlTest` (needs Java 21 for Robolectric SDK 36:
  `JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"`).
- Run the emulator regression tests (`/ft-regression`, both flavours); t05 covers record updates.

### Silent Failures Masking Root Cause

When restoring removed APIs (e.g., `appendPointToPolyLine`, `removePolyLineLastPoint`), watch for `instanceof` guards that silently return on wrong type. The bug may only surface as a crash in a different method later. Test end-to-end, not just compilation.

## Common Merge Scenarios

### Scenario 1: Upstream Modified File with Smap Changes

1. Get diff of upstream changes
2. Identify non-conflicting changes (apply directly)
3. Identify conflicts with smap code (manual resolution)
4. Preserve smap markers in resolution

### Scenario 2: Upstream Deleted/Moved File

1. Check if smap depends on the file
2. Find replacement in upstream
3. Update smap references
4. If no replacement, consider keeping deprecated version temporarily

### Scenario 3: New Upstream Feature Conflicts with Smap

1. Understand upstream intent
2. Check if smap already provides similar functionality
3. Decide: adopt upstream, keep smap, or hybrid approach
4. Document decision in commit message

## Critical Smap Integration Points

These files commonly have smap modifications in upstream ODK code:

- **Preferences**: `ProjectKeys.kt`, preference fragments
- **Form management**: `FormsRepository`, form-related activities
- **Instance handling**: `InstancesRepository`, submission logic
- **Authentication**: Login activities, credential handling
- **Database**: Migration scripts, DAO extensions

## Module Dependency Map

```
collect_app (main app)
├── depends on: forms, geo, entities, settings, strings, icons...
└── au.smap.fieldTask/ (all smap code lives here)

forms (form management)
├── FormsRepository interface
└── smap: extends with PROJECT, TASKS_ONLY columns

entities (entity management)
└── smap: minimal customization

settings (preferences)
├── ProjectKeys.kt
└── smap: KEY_SMAP_* constants
```

## Reference Files

For detailed patterns, consult:
- **`references/merge-patterns.md`** - Common merge conflict patterns
- **`references/smap-inventory.md`** - Complete smap customization inventory
- **`scripts/extract-smap.sh`** - Extract smap markers from file

## Quick Commands

```bash
# Compare file with upstream
git diff upstream/main -- path/to/file

# Find smap markers in changed files
git diff --name-only upstream/main | xargs grep -l "smap" 2>/dev/null

# Show smap lines in a file with context
grep -B2 -A2 "// smap" path/to/file
```
