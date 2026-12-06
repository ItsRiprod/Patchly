---
title: "Variables"
order: 14
published: true
draft: false
---
# Compute Values From Shared Variables

Hardcoding the same numbers across dozens of assets means a balance change is dozens of edits.
`.vars` files let you define numbers once and reference them from any patch, and `#` expression
keys do the math. The real case: hexcode gives all 25 armor materials Mana that splits across the
four pieces; instead of hand-tuning 99 `Amount` values, each piece derives its number from one
per-material total and a shared piece spread, so a rebalance edits a single line.

## Goal

- Give every Adamantite piece a Mana modifier whose value is `total * piece-spread`.
- Keep the spread (how Mana splits across Head/Chest/Legs/Hands) in one shared place, so changing
  it reshapes every set at once.
- Rebalance a whole material by editing one number.

## The variables

A `.vars` file holds numbers, booleans or text. Its filename is the scope, and it can live anywhere
under the same pack. Two files here: one shared, one per-material.

`Server/Item/Items/Armor/Armor.vars`
```json
{
  "Spread_Head": 0.15,
  "Spread_Chest": 0.2,
  "Spread_Legs": 0.275,
  "Spread_Hands": 0.375,
  "Mult_Mana": 1.0
}
```

`Server/Item/Items/Armor/Adamantite/Adamantite.vars`
```json
{
  "Mana": 80
}
```
> *Note: The file location of `.vars` files __does not matter__ - only the name does. You can put this anywhere. For convenience, I always place it close to where it is used*

## The patch

Suffix a key with `#` and its value becomes an expression. Reference a variable as
`$Scope.Name`.

`Server/Item/Items/Armor/Adamantite/Armor_Adamantite_Head.patch`
```json
{
  "Armor": {
    "StatModifiers": {
      "Mana?": [
        {
          "Amount#": "$Adamantite.Mana * $Armor.Spread_Head * $Armor.Mult_Mana", 
          "CalculationType": "Additive"
        }
      ]
    }
  }
}
```

Patchly evaluates the expression, writes the result to `Amount` (dropping the `#`), then merges as
normal. `80 * 0.15 * 1.0` is `12`, and a whole result is written as an integer.

## Resulting Asset

```json
{
  // ... rest of Adamantite Armor
  "Armor": {
    "StatModifiers": {
      "Mana": [
        {
          "Amount": 12,
          "CalculationType": "Additive"
        }
      ]
    }
  }
}
```

The Chest piece reads `$Armor.Spread_Chest` and lands `16`; Legs `22`; Hands `30`. Bump
`Adamantite.vars` `Mana` to `100` and all four recompute. Bump `Armor.vars` `Mult_Mana` to `2.0`
and every material's Mana doubles at once.

## Inline variables with `$Vars`

When a number only repeats inside one asset, a separate `.vars` file is overkill. Declare it in the
patch itself with a top-level `"$Vars"` object:

`Server/Item/Items/Armor/Adamantite/Armor_Adamantite_Head.patch`
```json
{
  "$Vars": { "Bonus": 8 },
  "Armor": {
    "StatModifiers": {
      "Mana?": [ { "Amount#": "$Bonus", "CalculationType": "Additive" } ],
      "Stamina?": [ { "Amount#": "round($Bonus / 3)", "CalculationType": "Additive" } ]
    }
  }
}
```

`$Vars` in `Armor_Adamantite_Head.patch` is exactly the same as an `Armor_Adamantite_Head.vars`
file: the scope is the filename up to its first dot, and any other patch can read it as
`$Armor_Adamantite_Head.Bonus`. The `$Vars` block itself never reaches the patched asset.

Inside `#` keys a bare `$Bonus` looks in the scope of the asset being built first, then in
`Globals`. That is why the patch above can use the short name. It works the same for a `.batch`:
its body is applied to each target in the folder, so a bare `$Bonus` in a batch reads each
target's own `Bonus`.

- **Others can still rebalance it.** Same-named scopes merge across packs exactly like `.vars`
  files, last one wins, and `$Priority` applies. Another mod can override `Bonus` with its own
  `Armor_Adamantite_Head.patch` or `Armor_Adamantite_Head.vars`, and your bare `$Bonus` follows. When a
  `.vars` file and an inline `$Vars` in the same pack set the same name at the same priority, the
  `.vars` file wins.
- **Gated like a `.vars` file.** A file that declares `$Vars` may only use packs and globals in its
  own `$Requires`. If that fails, both its variables and its body are skipped. A `.batch` that
  skips its folder does not remove the variables, so references from elsewhere keep working.
- **Only `.patch` and `.put`.** A `.batch` has no asset of its own, so it cannot declare `$Vars`;
  use a `.vars` file for folder-wide numbers.
- **Pick distinctive names when you need a shared scope.** Every file with the same name shares one
  scope, regardless of folder.

## Text and templates

A variable can hold text. In a `.vars` file or `$Vars`, a value without `#` is used exactly as
written, and a value with `#` is evaluated:

`Server/Item/Items/Armor/Adamantite/Adamantite.vars`
```json
{
  "Mana": 80,
  "Node": "Sign",
  "Raw": "$Mana * 2",
  "Label#": "Mana Amount: $Mana"
}
```

`$Adamantite.Node` is `"Sign"`, `$Adamantite.Raw` is the literal text `"$Mana * 2"`, and
`$Adamantite.Label` is `"Mana Amount: 80"`.

A `#` value, in a patch or a `.vars` file, is read in two steps:

1. **Math first.** If the whole value is valid math, it is evaluated. `"$Mana * 2"` is `160`.
2. **Otherwise it is a template**, read left to right:

| Piece | Meaning |
|---|---|
| `$Name`, `$Scope.Name` | replaced by the variable's value |
| `{...}` | forced math; an error inside is reported, never turned into text |
| `'...'` | literal text, nothing inside is processed |
| `''` inside quotes | one literal `'`, so `'it''s'` is `it's` |
| `\x` | the character `x` as-is: `\'`, `\{`, `\$`, `\\` |
| anything else | copied as-is |

With `$Mana = 20`:

| Value | Result |
|---|---|
| `"$Mana + 2"` | `22` (a number) |
| `"Mana Amount: $Mana + 2"` | `"Mana Amount: 20 + 2"` |
| `"Mana Amount: {$Mana + 2}"` | `"Mana Amount: 22"` |
| `"Mana Amount: '{$Mana + 2}'"` | `"Mana Amount: {$Mana + 2}"` |
| `"Mana Amount: '{'$Mana' + 2}'"` | `"Mana Amount: {20 + 2}"` |
| `"{$Mana}"` | `20` (a number) |

Inside math, `'text'` is a text value and `+` joins text when either side is text:
`"'Sign_' + $Index"` is `"Sign_3"`. `==` and `!=` compare two numbers or two texts and give `1` or
`0`, so `$Requires` can test `"$Biome == 'Desert'"`. Text used with `- * /`, a math function, or
compared with a number is an error.

A template result is always text. Plain math, or a value that is one `{...}` block, keeps its type.
Numbers placed in text drop a trailing `.0` and never use exponent notation; wrap them in
`round(...)` to control the decimals.

> **Backslashes in JSON.** The JSON reader removes one backslash before Patchly sees the value, so
> write `\\'` in the file to get a literal quote, or use `''` inside a quoted part, which needs no
> backslash.

## Notes

- **Two kinds of scope.** `Globals.vars` (exact spelling) is the one file you reference bare, as
  `$Name`, or as `$Globals.Name` like any other scope. Every other file is a named scope you
  reference as `$Filename.Name`. The filename is the scope and folders are ignored, so `Armor.vars`
  is reached as `$Armor.Spread_Head` wherever it sits.
- **Booleans are numbers.** A value of `true` is stored as `1` and `false` as `0`, so a flag can be
  multiplied like any other variable and used in `$Requires`. See [Feature-Flags](Feature-Flags).
- **`#` goes on the key, the expression is the value.** `"Amount#": "..."`. It resolves anywhere a
  value lives, including inside an array element like the `Mana?` one above. On success the `#`
  key is replaced by the plain key; a whole result writes as an integer (`12`), a fractional one as
  a decimal (`4.5`), and text as a string.
- **Math you can use:** `+ - * / ( )`, `== !=`, `'text'` and `round floor ceil abs int min max
  clamp`. Wrap in `round(...)` when you want clean integers, since `total * spread` rarely lands
  whole.
- **A `.vars` formula uses its own file and `Globals`.** Inside `Adamantite.vars`, `"Total#":
  "$Mana * $Some_Global"` works, and so does `$Adamantite.Mana`, but `$Armor.X` does not; do
  cross-scope math in the patch, where any scope is fair game. `Globals` formulas may use other
  globals. Variables resolve in dependency order, and a circular reference is reported with the
  whole chain. A bare name looks in the file first, so a variable that shadows a global reads the
  global as `$Globals.Name`.
- **A broken expression is skipped, not fatal.** An undefined variable leaves the `#` key in place
  and logs `[patcher] unresolved expression ...`; the field falls back to whatever the base had,
  and the rest of the asset is untouched. A syntax typo in plain math (a missing `)`) is the one
  case that does not error: the value is read as a template and written as text, so check the
  output when a number comes out as a string.
- **`.vars` files are never emitted as assets.** They exist only to feed expressions; nothing is
  written for them into the patched output. Same-named `.vars` across packs merge (and honour
  `$Priority`), so another mod can rebalance your numbers without touching your patches.
