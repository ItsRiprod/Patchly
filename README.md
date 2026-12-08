# Patchly

Patch JSON assets without rewriting it from the ground up. Zero dependancies.

Please read though the [official Patchly docs](https://wiki.hytalemodding.dev/mod/patchly) for comprehensive guides and examples!

*Why Patchly Exists*
Hytale's native `Parent: super` only inherits at the outer asset level - most nested codec fields (e.g. `Item.armor.StatModifiers`, `DamageResistance`) use `.append(...)` not `.appendInherited(...)`, so a normal JSON override replaces the whole sub-object and silently wipes everything it didn't restate.

*What patchly does*
Patchly allows you to "patch" your existing JSON files, when external mods you flag are present in the player's game, by reading the resolved base asset and deep-merging your `.patch` onto it, so you only write the difference.

Works on every registered `AssetPack` - folder, `.zip`, and `.jar` packs all. JSON-only modders can drop `Patchly.jar` into `mods/`; Java modders can bundle Patchly into their own jar via Gradle Shadow. Patchly coordinates with other instances of patchly to ensure only one patchly is running at a time. This means that your mod can work by itself, with other patchly mods, with the patchly.jar, and more. 

## How patches work

Create a new `.patch` file in the same directory as the asset you created, and start writing the fields you wish to add/change for that asset. Alternatively, clone any file from another mod and swap `.json` for `.patch` to start making a version of your original asset that fully integrates with the other mod. To patch `Armor_Iron_Head.json` in another pack, ship `Server/Item/Items/Armor/Iron/Armor_Iron_Head.patch` in your pack.

Patchly walks every pack, resolves the latest version of each target, merges your `.patch` onto it, and writes the result into a synthetic override pack that takes precedence.

### Minimal patch

```json
{
  "Armor": {
    "StatModifiers": {
      "Mana": [{ "Amount": 126, "CalculationType": "Additive" }]
    }
  }
}
```

Deep-merges field-by-field. `Mana` lands inside the parent's existing `StatModifiers` block; `Health` and other siblings stay intact.

### Replace vs append on arrays

Arrays REPLACE by default. Suffix the key with `+` to append instead:

```json
{
  "BlockType": {
    "Bench": {
      "Categories+": [
        { "Id": "Arcane_Hexcode", "Icon": "...", "Name": "..." }
      ]
    }
  }
}
```

The parent's existing `Categories` entries stay; this entry gets added to the end.

### Prepend on arrays

Suffix the key with `-` to add your entries at the FRONT instead of the end:

```json
{
  "Children-": [
    { "Id": "Hexcode", "Name": "hexcode.itemcategory.hexcode.name" }
  ]
}
```

Your entries land before the parent's, in the order you wrote them. `-` is symmetric with `+`
(creates the array if absent, supports `$Match`). It means prepend, NOT remove.

### Fill only if a key is missing

Suffix the key with `?` to write a value only when the target does not already define it. If the
key is present, the base wins and your value is dropped:

```json
{
  "Armor": {
    "StatModifiers": {
      "Mana?": [{ "Amount": 200, "CalculationType": "Additive" }]
    }
  }
}
```

An item that already has `Mana` keeps it; one without gets `200`. Presence-based, so it works for
any value type, and it is decided per key. This is the only way to let the base win - `$Priority`
only orders patches against each other, never against the base.

### Every child with `*`

Suffix a key with `*` to apply one value to every child of it: every key when it is an object, every element when it is an array. Inside an object, a bare `"*"` key does the same for that object:

```json
{
  "Drops*": { "Quantity": 25 },
  "Definitions": {
    "Written_Heart": { "Z": 1 },
    "*": { "Z": 0 }
  }
}
```

Every drop gets `Quantity: 25`, and every state gets `Z: 0` except `Written_Heart`, because a key you name in the same patch wins. The value is a normal patch applied once per child (`+`, `~`, `?`, `#`, `$Import` and nested `*` all work inside it), it only reaches children of the same type, and entries the same patch adds get it underneath their own keys.

### `$Requires` - only apply if specific packs are installed

Single pack:

```json
{
  "$Requires": "Riprod:Hexcode",
  "Armor": { ... }
}
```

Multiple packs (all must be present):

```json
{
  "$Requires": ["Riprod:Hexcode", "Author:SomeOtherPack:^0.5.0"],
  "Armor": { ... }
}
```

Pack ids are matched against `AssetPack.getName()` (i.e. `Group:Name` from the target mod's manifest). If anything's missing the patch is skipped with a log line.

Entries in the list are ANDed. Inside one entry, comma-separated packs are ORed, and a leading `-` requires a pack to be absent:

```json
{ "$Requires": ["Author:A", "-Author:B", "Author:C,Author:D"] }
```

reads as `A && !B && (C or D)`. Avoid commas inside a version range, since the comma is the OR separator.

#### Feature flags in `$Requires`

Any entry without a colon is an expression over your `.vars` variables instead of a pack id. It passes when the result is greater than zero. `.vars` values may be `true`/`false` (stored as `1`/`0`), so a global in `Globals.vars` works as a flag:

`Server/Globals.vars`
```json
{ "AssetIsEnabled": true, "OtherAssetFlag": -15, "SomeNumber": -1 }
```

```json
{ "$Requires": ["$AssetIsEnabled", "-$OtherAssetFlag", "abs($SomeNumber * 2)", "Riprod:SomePack,$Globals.AssetIsEnabled"] }
```

Flags mix freely with pack ids under the same AND/OR/NOT rules. A global is referenced bare (`$Name`) or qualified by its file (`$Globals.Name`); both are the same variable. A leading `-` is boolean NOT, so `-$Flag` passes when the flag is `0` or below (including `-$Zero`, since `0` is not greater than `0`). An expression that references an unknown variable evaluates false and gates the source; `/patchly explain <target>` shows the reason.

What may gate what: `Globals.vars` may only be gated by packs, a named `.vars` (or a `.patch`/`.put` that declares `$Vars`) may be gated by packs and globals, and every other `.patch`/`.put`/`.batch` may use every scope.

### `$Priority` - pick a winner on conflicts

Integer, default `0`. Lower applies first, higher applies last → higher wins on field conflicts. Tie-break is pack load order.

```json
{
  "$Priority": 100,
  "Armor": {
    "StatModifiers": {
      "Mana": [{ "Amount": 9999, "CalculationType": "Additive" }]
    }
  }
}
```

Two mods patching the same field both apply, but the higher `$Priority` writes last. Lower-priority `+` appends still stack onto fields the higher patch didn't touch.

### Reserved keys

Anything top-level prefixed with `$` is metadata - stripped before merge, never reaches the synthesized asset. `$Requires`, `$Priority`, `$Import` and `$Vars` have semantics (`$Match` works inside array elements); `$Comment` (or any other `$Foo`) is free for your own notes.

## Using it

### As a standalone (asset-only mods)

Drop `Patchly-X.Y.Z.jar` into your server's `mods/` folder alongside your asset pack. That's it. Patchly will scan, merge, register.

### As a bundled dep (Java mods)

Add the Shadow plugin and depend on the lib jar.

`build.gradle`:

```groovy
plugins {
    id 'java'
    // Recommended to use azuredoom.hytale-tools as the dev wrapper. Otherwise, include https://maven.hytalemodding.dev/releases
    id 'com.azuredoom.hytale-tools' version '1.0.48'
    id 'com.gradleup.shadow' version '8.3.5'
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of((project.java_version as String).toInteger())
    }
}

// a dedicated configuration so ONLY Patchly is shaded, not your compile deps
configurations {
    shaded
}

dependencies {
    // compile against the API, and mark it for shading into the final jar
    // 3.+ tracks the latest 3.x release without jumping a breaking major
    shaded 'com.riprod:patchly:3.+'
    implementation 'com.riprod:patchly:3.+'
}

tasks.named('shadowJar') {
    archiveClassifier = ''                              // shadow jar IS the published artifact
    mergeServiceFiles()
    configurations = [project.configurations.shaded]    // shade only what's in `shaded`
}

tasks.named('jar') { enabled = false }                  // disable the thin jar
tasks.named('build') { dependsOn tasks.named('shadowJar') }
```
ENSURE YOU SYNC GRADLE (Ctrl+Shift+O in Intellij IDEA)

Gradle caches dynamic versions for 24 hours - run `./gradlew build --refresh-dependencies` to pick up a new 3.x immediately.

Then in your `JavaPlugin`:

```java
import com.riprod.patchly.PatchManager;

public final class MyPlugin extends JavaPlugin {
    private final PatchManager patchManager;

    public MyPlugin(JavaPluginInit init) {
        super(init);
        patchManager = new PatchManager(this);
    }

    @Override protected void setup() {
        patchManager.install();
    }
}
```
> Note: When doing `./gradlew runServer` for testing, you cannot have Patchly.jar in the ./mods folder as well as your dependency. This is because the devserver will scan your deps and find your Patchly.jar's manifest.json and register it also as it's own pack. if it also exists in ./mods/ then it will register twice and die. You do not need Patchly.jar in your mods/ folder anyways, so just delete it lol 

If both standalone `Patchly.jar` and a bundling mod are installed in the same JVM, each votes its version and the newest one becomes the single active owner; older copies defer and noop. The decision is final at boot. No duplicate work, no conflicts.

### Reading variables and flags from Java

`PatchlyAPI` is a static API that works from any copy of Patchly, including one that lost the election, because the active copy publishes the resolved variables through JDK objects shared across the JVM:

```java
import com.riprod.patchly.api.PatchlyAPI;

PatchlyAPI.getFlag("AssetIsEnabled");      // true when the global is > 0
PatchlyAPI.getNumber("Adamantite.Mana");   // 0 when missing
PatchlyAPI.getString("Adamantite.Node");   // null when missing or not text
PatchlyAPI.get();                          // number variables: Map<scope, Map<name, value>>, globals under "Globals"
PatchlyAPI.whenReady().thenAccept(vars -> ...);   // completes after the first rebuild
PatchlyAPI.onChange(vars -> ...);                 // fires when any resolved variable actually changed
```

Variables are empty until Patchly's first rebuild after `LoadAssetEvent`, so a read during `setup()` sees nothing; use `whenReady()` for boot-time work. Change listeners run on whichever thread triggered the rebuild (it may be the file watcher), so dispatch to a world thread yourself. `/patchly vars` prints the current snapshot.

## Notes

- Hot reload works for `.patch` files in folder-pack mods (jar/zip packs apply once on register; no live-reload there).
- Output lives in `MODS_PATH/<group>_<name>_PatcherOverrides/` and is wiped on every cold start.
- `[AssetModule] Skipping pack at ..._PatcherOverrides: missing or invalid manifest.json` at boot is benign - the synthetic pack registers programmatically, not via filesystem scan.
