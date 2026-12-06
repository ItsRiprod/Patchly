---
title: "Every Child With *"
order: 17
published: true
draft: false
---
# Apply One Value To Every Child

Sometimes the same change has to land inside every entry of an object or every element of an
array, and the only difference between targets is a value or two. Writing it out per entry means
repeating the same block over and over. The real case: Postly gives 22 signs eleven `Written_*`
states each, and every state carries a particle that needs that sign's own `TargetNodeName` and
`PositionOffset`. That is 242 nearly identical blocks.

## Goal

- Declare the eleven states once, for every sign.
- Give each sign its own node name and offset with a single short block.

## The folder default

A `.batch` declares the states once for every sign in the folder. The `.batch` merges before each
sign's `.patch`, so the states exist by the time the sign's patch runs.

`Server/Item/Items/_.batch`
```json
{
  "BlockType": {
    "InteractionHint": "server.interactionHints.edit",
    "Interactions": { "Use": "Postly_Sign_Use" },
    "State": {
      "Definitions": {
        "Written_Exclamation": {
          "Particles+": [ { "SystemId": "Written_Sign_Exclamation", "ClearParticlesOnRemove": true } ]
        },
        "Written_Heart": {
          "Particles+": [ { "SystemId": "Written_Sign_Heart", "ClearParticlesOnRemove": true } ]
        }
      }
    }
  }
}
```

## The per-sign patch

`Key*` applies its value to every child of `Key`. Here it reaches every state, and `Particles~`
merges into the first particle of each one.

`Server/Item/Items/Furniture/Feran/Furniture_Feran_Sign.patch`
```json
{
  "BlockType": {
    "State": {
      "Definitions*": {
        "Particles~": [ { "TargetNodeName": "Node", "PositionOffset": { "Z": 0.01 } } ]
      }
    }
  }
}
```

## Resulting Asset

```json
{
  // ... rest of the Feran sign
  "BlockType": {
    "InteractionHint": "server.interactionHints.edit",
    "Interactions": { "Use": "Postly_Sign_Use" },
    "State": {
      "Definitions": {
        "Written_Exclamation": {
          "Particles": [ {
            "SystemId": "Written_Sign_Exclamation",
            "ClearParticlesOnRemove": true,
            "TargetNodeName": "Node",
            "PositionOffset": { "Z": 0.01 }
          } ]
        },
        "Written_Heart": {
          "Particles": [ {
            "SystemId": "Written_Sign_Heart",
            "ClearParticlesOnRemove": true,
            "TargetNodeName": "Node",
            "PositionOffset": { "Z": 0.01 }
          } ]
        }
      }
    }
  }
}
```

A sign with no node name simply leaves `TargetNodeName` out of its block.

## Two forms

| Key | Reaches |
|---|---|
| `"*": {...}` inside an object | every key of that object |
| `"Key*": {...}` where `Key` is an object | every key of `Key` |
| `"Key*": {...}` where `Key` is an array | every element of `Key` |

`"Definitions*": {...}` and `"Definitions": { "*": {...} }` do the same thing. Use the second form
when you also want to set specific keys in the same object.

Arrays work the same way. Give every drop a quantity:

```json
{ "Drops*": { "Quantity": 25 } }
```

## Notes

- **The value is a normal patch.** It is applied to each child as if you had written it under that
  child, so `+`, `-`, `~`, `?`, `null` deletes, `$Match`, `$Import`, `#` expressions and nested `*`
  all work inside it. A `#` key reads the variables of the asset being built, so one `.batch` can
  produce different values per target.
- **Only matching types.** An object value only reaches children that are objects, a plain value
  (number, text, boolean) only reaches plain children, and an array value only reaches arrays.
  `"Stats*": 0` zeroes every number in `Stats` and leaves a nested object alone. `*` never changes
  a child's type.
- **The more specific value wins.** A key you name in the same patch beats `*`:
  `"Definitions": { "Written_Heart": { "Z": 1 }, "*": { "Z": 0 } }` gives Heart `1` and every other
  state `0`. Between files, `$Priority` and load order decide as usual.
- **New children get it too.** A key or array element that the same patch adds receives the `*`
  value first, then its own keys on top. `"Drops*": { "Quantity": 25 }` next to
  `"Drops+": [ { "ItemId": "Gold" } ]` gives the new Gold drop a quantity of 25, unless the Gold
  entry sets its own. This applies to new objects; a new number or array is just your value.
- **Nothing to reach is fine.** A missing or empty `Key` does nothing and logs nothing.
- **Filtering.** `*` reaches everything. To change only some elements of an array, use `~` or `+`
  with `$Match`, which updates every element whose field matches.
- **`$Requires` gates the whole value.** Put it inside the `*` value to apply it only when a pack or
  flag is present.
