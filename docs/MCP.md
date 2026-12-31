# MCP

Open **Settings → Advanced** and enable **MCP server** to show its settings.
Turning the server off hides the controls and keeps your configuration.
HTTPS and **Require API key** default to on, including on upgrade. Existing
HTTP clients need to change their URL, trust the PEM and provide a key.

## Connect a client

1. Choose **Off**, **HTTP** or **HTTPS** for each network. All use the same
   port, **8765** for debug and **8766** for release. Turn off unused networks.
2. Tap **Download PEM**. Lofit generates a certificate authority (CA) on
   first use. Transfer this public certificate to your client over a trusted
   channel. The CA private key stays in Android Keystore.
3. Tap **Add API key**, enter a unique name, select permissions and tap
   **Create**. Copy the key now. It appears only once. Use a separate key
   per client.
4. On Android 17 and later, tap **Allow local network** if shown for LAN
   access. Copy the appropriate URL from Settings.
5. Configure the client's Streamable HTTP transport to trust the PEM and
   send `Authorization: Bearer YOUR_KEY` with each request.

| Network | Addresses |
| --- | --- |
| Localhost / USB | Loopback, including ADB port forwarding |
| Private LAN | Private IPv4 addresses on Wi-Fi or Ethernet |
| VPN | VPN addresses in `100.64.0.0/10` or `fd7a:115c:a1e0::/48` |

Both ends of each connection must be in the same address group. The VPN
option works with any Android VPN using the listed ranges.
For Tailscale, allow the port in your tailnet policy. Use numeric IPs
instead of MagicDNS names. When a phone IP changes, update the URL in the
client. Lofit issues a new server certificate for the new IP automatically.

**HTTP exposes data and keys on an unencrypted network.** Use HTTPS for Wi-Fi.
Disabling HTTPS keeps the CA. **Regenerate** replaces the CA after confirmation.
Replace the PEM in every HTTPS client and restart those clients. Keys stay valid.

The trash icon revokes one key after confirmation. Lofit stores names, key hashes and permissions
on the device, outside app backups. With **Require API key** on and no keys,
clients cannot call tools.

### Codex CLI

Save the downloaded PEM as `~/.codex/lofit-mcp-ca.pem`. In Bash, use your
phone's URL in place of the example and paste the key at the hidden prompt.

```bash
export CODEX_CA_CERTIFICATE="$HOME/.codex/lofit-mcp-ca.pem"
read -rsp 'Lofit API key: ' LOFIT_TOKEN && echo
export LOFIT_TOKEN
codex mcp add lofit --url https://192.168.1.42:8766/mcp --bearer-token-env-var LOFIT_TOKEN
codex
```

Register the server once. Supply both environment variables whenever you start
Codex. [Codex CA trust](https://learn.chatgpt.com/docs/auth) applies across
Codex connections. If using another custom CA, include both certificates in
the PEM bundle. See [Codex MCP configuration](https://learn.chatgpt.com/docs/extend/mcp?surface=cli).

### USB and emulator

For debug, run `adb forward tcp:8765 tcp:8765` and use
`https://127.0.0.1:8765/mcp`. For release, substitute 8766 in both places.
When multiple devices are connected, use `adb -s DEVICE_SERIAL forward ...`.
If you selected HTTP for localhost, use `http://` and skip the PEM step.

### Availability

The listener runs while the app's activity exists, including in the background.
It starts asynchronously, so a client may need to retry immediately after launch.
Android may pause network access while the phone sleeps. Wake the phone and
reopen Lofit if the endpoint times out. Turning MCP off closes the server.
The settings persist across restarts.

## Permissions

Each new key starts with no permissions selected. Existing keys keep the
permissions previously shared by all clients. Tap the shield beside a
key’s name, change the selection and tap **Save**. The key stays valid.
Changes take effect immediately for that key. Disabled tools disappear from
`tools/list` and direct calls fail even with a cached tool list. Refresh the
client's tools after editing.

Turning **Require API key** off enables **Permissions without a key**.
Anyone who can reach the server can omit the key to get that access,
including other apps on the phone. Check this selection carefully. Fresh
installations allow all tools without a key if you disable authentication.
Requests that supply a key still use that key's permissions. Invalid or
revoked keys are rejected.

Each entity has separate read and write permissions. Write access includes
deletion, including discarding the active workout under `workout_write`.

| Entity | Read | Write |
| --- | --- | --- |
| Routines | `routine_read` | `routine_write` |
| Exercise catalog | `exercise_read` | `exercise_write` |
| Workout history | `history_read` | `history_write` |
| Active workout and its rows | `workout_read` | `workout_write` |
| Food items | `food_item_read` | `food_item_write` |
| Recipes | `food_recipe_read` | `food_recipe_write` |

To use another port, enter it in Settings and tap **Apply**. When MCP is on,
the current listener stays available until the new port opens. If the port is
unavailable, the old setting stays in effect. Use the new port in your MCP URL,
ADB forward command, and VPN rules.

Write tools return the saved object even if the corresponding read tool is off.
Delete tools act immediately without an on-device confirmation.

## Protocol

The server implements [MCP Streamable HTTP](https://modelcontextprotocol.io/specification/2025-11-25/basic/transports)
with JSON responses, supporting protocol versions `2025-03-26`, `2025-06-18`
and `2025-11-25`. It has no sessions or SSE stream. Send `initialize`, then
`notifications/initialized`. Use `tools/list` for schemas and `tools/call` to run a tool.

| Tool | Action |
| --- | --- |
| `get_routines` | Read saved routines, exercises, notes and planned sets. |
| `get_exercises` | List built-in and custom exercises with IDs. Optionally filter by name, muscle, alias or tracking terms. |
| `get_history` | Read saved workouts and logged sets, newest first. |
| `create_routine` | Save a new routine with generated IDs. |
| `create_exercise` | Save a custom exercise with a generated ID. Requires `name`; `primaryMuscle` is optional when `cardio` is true. |
| `edit_exercise` | Update a custom exercise by `exerciseId`; omitted fields stay unchanged. |
| `edit_routine` | Edit a routine by `routineId`. |
| `get_active_workout` | Read `activeWorkout`, or null if none is running. |
| `edit_workout_exercise` | Edit one active workout row and its sets by `workoutId` and `workoutExerciseId`. |
| `add_workout_exercise` | Append one or more exercises using `workoutId` and either `exerciseId` or `exerciseIds`. |
| `replace_workout_exercise` | Swap one active workout row by `workoutId`, `workoutExerciseId` and the new `exerciseId`. |
| `delete_workout_exercise` | Remove one active workout row and its sets by `workoutId` and `workoutExerciseId`. |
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

Deletes take the specified IDs and return `deletedId`. Read the ID from the
corresponding object's `id` field. Edits keep omitted fields. When supplying an
array, include every entry you want to keep, in order.

## Exercise search

Pass `{"query":"cable back weighted","limit":10}` to `get_exercises`.
The optional `query` accepts up to 200 characters. As in **Add exercise**,
each word can match a different field. Matching ignores case and recent
matches come first. Omit `query` or leave it blank to keep catalog order.

Pagination applies after filtering. Both `total` and `nextOffset` refer to
the matching exercises.

## Routines and workouts

Use the active workout’s `id` from `get_active_workout` as `workoutId`. To edit,
replace or remove an exercise, pass the row's `exercises[].id` as
`workoutExerciseId`. These tools return the updated `activeWorkout`. Stop any
running set first.

`add_workout_exercise` accepts one catalog `exerciseId` or a nonempty array
of `exerciseIds` from `get_exercises`. Supply exactly one of these fields.
The app appends rows in order and uses the same defaults as **Add exercise**
for each row, taking the last logged sets or one default set. If any ID is
invalid or the workout would exceed 200 exercises, nothing is added.

```json
{
  "name": "add_workout_exercise",
  "arguments": {"workoutId": 81, "exerciseIds": [14, 23, 35]}
}
```

To remove one row, call `delete_workout_exercise` with the active workout's
`workoutId` and the row's `workoutExerciseId` from `exercises[].id`. Stop any
running set first. This removes that row's planned and logged sets and
unlinks its superset partner. Other rows, the catalog and saved workouts
stay intact. The response includes the removed row's `deletedId` and the
updated `activeWorkout`, which stays active even if it is empty.

`replace_workout_exercise` takes the new catalog `exerciseId` and follows
the app’s **Replace exercise** action.
It uses the replacement’s last logged sets for the same tag. Without matching
history, it reuses compatible values from the current plan, including weights
when both exercises are weighted. An empty plan gets one default set.

If type, weighting and sidedness match, completed sets keep their slots in
the new plan. Fully logged rows only change exercise. Otherwise completed
sets stay on the original exercise and the replacement gets its own plan.
An incompatible swap with no pending sets fails.

`edit_routine` accepts `name`, `defaultRestSeconds`, `autoStartCardio` and
`exercises`. Include an existing row’s `id` to keep its identity and omitted
fields. For a new row, supply `exerciseId` from `get_exercises` and omit `id`.

`edit_workout_exercise` edits only the chosen row. Both routine rows and
active workout rows accept `note`, `tag`, `restSecondsOverride`, `manualMeasurement`,
`pauseEverySecondSet` and `plannedSets`. Set `restSecondsOverride` to null to
restore default rest. A null tag clears it. Changing a workout row's tag
refreshes the note and set defaults from matching history as in the app.
Explicit notes and plans take precedence.

Supplying `plannedSets` replaces that row's plan. Include every set to keep,
using its `id` to retain omitted fields. Omit `id` for new sets. Set `done` to
true to log a workout set or false to undo it. Undo completed sets before
removing their plans. Editing a completed set updates its linked log. Use
`actualHoldSeconds` for measured time.

This call logs the first set and keeps the second unchanged.

```json
{
  "name": "edit_workout_exercise",
  "arguments": {
    "workoutId": 81,
    "workoutExerciseId": 82,
    "plannedSets": [{"id": 83, "reps": 10, "done": true}, {"id": 84}]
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

Omitting `plannedSets` on a new routine row creates three normal sets with 8 reps, zero weight and
the exercise's minimum hold duration. `create_routine` always saves a new routine.
