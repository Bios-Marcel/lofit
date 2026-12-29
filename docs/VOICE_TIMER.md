# Voice commands

Turn on **Voice commands** in the active workout's options menu. It defaults to
off for each new workout and stays enabled for that workout after reopening.
Allow microphone access when prompted.

- Say “time” to start or stop a manual timer.
- Say “done” to complete the current set.
- Say “skip” to end rest.

A running manual timer takes priority. Scale-controlled sets are excluded from
voice start. Use the set fields to edit weight, repetitions and goal time.

## Voice training

Open **Settings → Workouts → Voice training** to train or retrain at any
time, including before a workout. If you have no saved profile, turning on
**Voice commands** in a workout opens training automatically. Choose **Start**
to train and enable commands, **Skip** to allow any voice for this workout,
or **Cancel** to leave commands off.

Use the microphone and distance you normally use for workouts.
In a quiet place, say the word on
screen once, then wait for the counter to advance. Repeat five times each for
“time”, “done” and “skip”. Training pauses workout commands. Leaving training
early discards the new samples and preserves any previous profile.

After all three words, LoFit filters commands in every workout where you
enable voice commands, including with the screen locked. Training from
Settings keeps the current workout’s voice switch unchanged. You can also
delete the profile from Settings. Without a profile anyone can use enabled commands.

The filter can miss your commands and accept similar voices or recordings.
Changing microphones, gym noise and speaking while out of breath can affect
recognition. A profile adds a short delay while LoFit waits for the word to end.

## Offline processing

The APK includes the Vosk speech model and WeSpeaker speaker model. Both
run locally. Audio stays in memory. Only the three averaged voice signatures
are saved. LoFit includes the profile in ZIP backups. Set a backup password
to protect it. No network, accounts or runtime downloads are needed.
Source, license and checksums are
in `app/src/main/assets/voice-time/NOTICE.txt`.

The workout service reads 20 ms of audio at a time. Without a profile it
uses streaming partial results. With a profile it uses the final word times
to extract that command from a three-second rolling buffer. It compares
the speaker signature against the saved signature for that same word.
For a borderline mismatch, LoFit rechecks the same audio at slightly faster
and slower speeds. Each retry needs a stronger match. The saved profile
stays unchanged.
Missing timings and failed verification discard the command. Finishing
or discarding the workout releases the microphone and models.

Run recognition and lifecycle checks on one emulator. Add `--serial SERIAL`
to reuse a running test emulator.

```sh
./scripts/test-sharded.py --shards 1 --class lofit.TimeKeywordDetectorTest,lofit.VoiceTimerFlowTest,lofit.OfflineTimerVoiceTest
```
