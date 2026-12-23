# MCP

Enable **MCP server** in Settings in each app. Debug uses port **8765**; release
uses **8766**, so both apps can run MCP at the same time. The server listens at
`http://127.0.0.1:PORT/mcp` while the app's activity exists, including in the
background. Reopen the app after Android stops it. Turning the switch off or
resetting app data closes the server. The setting persists across app restarts.

Choose **Settings → Advanced → MCP tools** and tap **Save** to change access
for all clients. Changes take effect immediately. Disabled tools disappear from
`tools/list` and direct calls fail, even from a client with a cached tool list.
Refresh the client's tools after changing access. You can configure tools while
the server is off. New setups start with all tools selected, including deletes.
Upgrading with the server already enabled keeps only the original six tools
selected until you enable more.

To use another port, enter it in Settings and tap **Apply**. The change restarts
the listener and persists across app restarts. Use the new port in your MCP URL,
ADB forward command, and Tailscale rules.

To connect the debug app from a computer over USB or an emulator:

```sh
adb forward tcp:8765 tcp:8765
```

Set your MCP client's Streamable HTTP URL to `http://127.0.0.1:8765/mcp`.
For release, forward `tcp:8766 tcp:8766` and use `http://127.0.0.1:8766/mcp`.
When multiple devices are connected, use `adb -s DEVICE_SERIAL forward ...`.
For direct access over Tailscale, enable Tailscale on both devices and use
`http://PHONE_TAILSCALE_IP:8765/mcp` (IPv6: `http://[PHONE_TAILSCALE_IPV6]:8765/mcp`).
Settings shows the phone's numeric Tailscale URLs while MCP is enabled. Use an IP
address rather than a MagicDNS name. Use port 8766 for release. Tailnet access
rules must permit TCP 8765 for debug and TCP 8766 for release.
The listener handles VPN reconnects without an app restart; reopen Settings to
refresh the displayed addresses after connecting Tailscale.
Android may pause network access while the phone is locked or asleep. Wake and
unlock the phone and reopen Lofit if the endpoint times out.

Only loopback and Tailscale source/destination addresses are accepted; ordinary
LAN and public network requests receive HTTP 403. Tailscale authenticates remote
devices and encrypts traffic; there is no separate MCP login. Devices permitted
by your tailnet rules can call every enabled tool while MCP is on. Write
tools return the saved object even if the corresponding read tool is off.
Delete tools act immediately without an on-device confirmation.
Host and Origin checks accept only localhost, loopback IPs and the phone's current
Tailscale IPs. The Android internet permission permits the listening socket.

The server implements [MCP Streamable HTTP](https://modelcontextprotocol.io/specification/2025-11-25/basic/transports)
with JSON responses, supporting protocol versions `2025-03-26`, `2025-06-18`
and `2025-11-25`. It has no sessions or SSE stream. Send `initialize`, then
`notifications/initialized`. Use `tools/list` for schemas and `tools/call` to run a tool.

| Tool | Action |
| --- | --- |
| `get_routines` | Read saved routines, exercises, notes and planned sets. |
| `get_exercises` | Read the built-in and custom exercise catalog, including IDs. |
| `get_history` | Read saved workouts and logged sets, newest first. |
| `create_routine` | Save a new routine with generated IDs. |
| `create_exercise` | Save a custom exercise with a generated ID. Requires `name`; `primaryMuscle` is optional when `cardio` is true. |
| `edit_exercise` | Update a custom exercise by `exerciseId`; omitted fields stay unchanged. |
| `edit_routine` | Edit a routine by `routineId`. |
| `get_active_workout` | Read `activeWorkout`, or null if none is running. |
| `edit_active_workout` | Edit the current workout by `workoutId`, including logged sets. |
| `get_items` | List saved food items with product weights, prices, portions and nutrients. |
| `add_item` | Save a food item with a generated ID. |
| `edit_item` | Update a food item by `itemId`. |
| `get_recipes` | List recipes with item IDs and quantities. |
| `add_recipe` | Save a recipe with a generated ID. |
| `edit_recipe` | Update a recipe by `recipeId`. |
| `delete_routine` | Delete one routine by `routineId`. Existing workouts stay unchanged. |
| `delete_exercise` | Delete a custom exercise by `exerciseId` if no routine or workout references it. |
| `delete_active_workout` | Discard the active workout and its sets by `workoutId`. |
| `delete_history` | Delete one saved workout by `workoutId`. Personal record snapshots stay intact. |
| `delete_item` | Delete a food item by `itemId` after removing it from recipes. |
| `delete_recipe` | Delete one recipe by `recipeId`. |

Deletes take just the specified ID and return `deletedId`. Read the ID from the
corresponding object's `id` field. Edits keep omitted fields. When supplying an
array, include every entry you want to keep, in order.

## Routines and workouts

Both edit tools accept `name`, `defaultRestSeconds`, `autoStartCardio` and
`exercises`. Active workouts also accept a workout-wide `note`. For an existing
exercise row or planned set, include its nested `id` to keep its identity and
any omitted fields. For a new exercise row, supply `exerciseId` from
`get_exercises` and omit `id`. Set `restSecondsOverride` to null to restore the
default rest time. Rows also accept `tag`, `manualMeasurement` and
`pauseEverySecondSet`. A null tag clears it.

In an active workout, set `done` on a planned set to true to log it or false to
undo. Use `actualHoldSeconds` for the measured duration of a timed set.
Editing a completed set also updates its linked log. Undo completed sets
before removing their plans or exercise rows. Stop running timers or live
measurements before replacing exercises.

For example, this call logs the first set of a workout with one exercise
and two planned sets. The second set stays unchanged.

```json
{
  "name": "edit_active_workout",
  "arguments": {
    "workoutId": 81,
    "exercises": [{
      "id": 82,
      "plannedSets": [{"id": 83, "reps": 10, "done": true}, {"id": 84}]
    }]
  }
}
```

## Food

`add_item` requires `name` and a positive `weightGrams` for the whole product.
Optional fields are `price` for the whole product, `defaultPortionGrams` and
grams per 100 g of product in `proteinPer100g`, `fiberPer100g`, `carbsPer100g`,
`sugarPer100g`, `fatPer100g` and `saltPer100g`. Price and nutrients default
to zero. Each nutrient must be between 0 and 100. Sugar cannot exceed carbs.
Set `defaultPortionGrams` to null to clear the portion. Close the food editor
on the device before editing or deleting existing items or recipes.

`add_recipe` requires a name and a nonempty list of items. Use IDs from
`get_items`. Changing or deleting items or recipes preserves past meal totals.

```json
{
  "name": "add_recipe",
  "arguments": {
    "name": "Overnight oats",
    "items": [{"itemId": 17, "grams": 60}, {"itemId": 19, "grams": 150}]
  }
}
```

## History and exercises

In `get_history`, omitted logged-set measurements (`weightKg`, `reps`, `holdSeconds`)
mean zero. An omitted `plannedSetId` means the set has no linked plan.

Exercise writes support `name`, `type` (`REPETITIONS` or `TIMED`), `primaryMuscle`,
`secondaryMuscles`, `weighted`, `asymmetric`, `cardio`,
`minimumHoldSeconds`, and `liveMeasurement`. Both muscle fields accept comma-separated
names from the tool schema. One primary earns full set credit. Multiple primary
muscles earn 75% each. Secondary muscles earn 25% each.
Live measurement requires a timed, weighted exercise.
Cardio defaults to false. Timed cardio sets can auto-start after zero rest.
For cardio exercises, omit `primaryMuscle` on creation or pass an empty string to
clear it. Turning cardio off requires a primary muscle. The app shows “Cardio”
in place of the primary muscle label for cardio exercises.
New exercises default to repetitions, weighted, symmetric, a 30-second minimum
hold, no secondary muscles, and no live measurement. Timed exercises default to
unweighted. Edits preserve the exercise ID; built-in exercises cannot
be edited. Use the returned ID to add the exercise to a routine.

`edit_exercise` also accepts `imageBase64`: standard base64-encoded image bytes
(PNG, JPEG, WebP, or another Android-supported format), up to 5 MiB decoded.
Send the base64 string without a data URL prefix or whitespace. Omit this field
to keep the picture; send `null` to remove it. Pictures are stored in the app as
WebP at a maximum of 1024 pixels on the longest edge. The response includes the
saved `imageFile` name. Invalid uploads leave the exercise and its picture intact.

## Pagination and IDs

List tools accept `offset` (default 0) and `limit` (default 100, max 200).
Results include `total` and `nextOffset`; keep reading until `nextOffset` is null.
Exercise weights use kilograms. Timestamps use Unix milliseconds. Requests are limited
to 8 MiB, including base64 picture data. Routine names, exercise IDs, numbers,
set types and sides are validated before the routine is saved.

LoFit IDs are integers. Refresh cached IDs with `get_exercises` after upgrading
or restoring a backup. JSON-RPC request IDs still accept strings or numbers.

## Creating a routine

This `tools/call` example uses the bench press ID from `get_exercises`.

```json
{
  "name": "create_routine",
  "arguments": {
    "name": "Strength",
    "defaultRestSeconds": 120,
    "exercises": [{
      "exerciseId": -313779815,
      "note": "Slow descent",
      "plannedSets": [{"type": "NORMAL", "weightKg": 40, "reps": 8}]
    }]
  }
}
```

Omitting `plannedSets` creates three normal sets with 8 reps, zero weight and
the exercise's minimum hold duration. `create_routine` always saves a new routine.
