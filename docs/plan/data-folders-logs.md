# Data folders, layout 2 (owner, 2026-11-29)

The owner's request: the `sosgsgmp` folder sorted so the reports hold only the joining players' saves and every log sits by campaign; the game's crash files copied in; the recorder copied to the logs and to the campaigns.

## What was decided

From the owner's answers on 2026-11-29:

- **Logs:** everything but saves goes to `logs\<campaign id>\`. This PC's own session log moves there once the session knows its campaign; on the host, each joining PC's files (logs, recorder stream, crash files, campaign records, incident copies) go to `logs\<campaign id>\<slot>-<name>\`.
- **Reports:** `reports\<campaign id>\<slot>-<name>\` keeps the joining PCs' `.save` files only.
- **Crash files:** at each Host or Join, the game's `error*.txt` of the last week not copied yet go to `logs\crashes\`.
- **Recorder:** a copy at each session's end beside its log, and one at each campaign save beside its record (`campaigns\<campaign id>-<number>.rec`).

Chosen in the plan and approved with it: the newest 20 save copies per campaign are kept; the Steam log stays in `logs\` (one game process's Steam log can cover several campaigns); the copies in the logs (incidents and session ends) are capped at the newest 40 together.

## Built

- `DataLayout` version 2: the new folders, and a one-time move of an older folder (the reports' non-save files to the same place in the logs, `reports\sent.txt` to `logs\`, the recorder's incident copies to `logs\`).
- `ReportStore` takes two folders: saves into the reports, the rest into the logs.
- `PlayLog.moveTo`: close, move, reopen for appending; a failed move keeps writing where it was. `MpLog` moves the log once `setup.campaign()` is known; `ReportOutbox.follow(Supplier<Path>)` follows it.
- `CrashCopies`, `CampaignStore.recorderFile` / `pruneRecorderCopies` (and `rotate` deletes a copy with its record), `IncidentCopies.prune` over the whole logs tree.
- `SessionCopy`, added after the first twopc run: Exit to desktop, a closed window, a crash and the autopilot all end the process before `MpLog.end()`, so the session copy is promised by a marker beside the live recorder file and made at the next Host or Join when the end didn't come.
- Tools: `twopc.session_logs` (this PC's logs in `logs\` and `logs\<campaign>\`), used by `battles3.py` and `raid3.py`; `raid3.py prep` reads a joining player's record from the logs.

## State on 2026-11-29

- `gradlew.bat build`: PASS, 405 `@Test` methods. New tests: `DataLayoutTest` (the version 1 move), `ReportsTest` (saves apart from the logs; a followed log that moves), `PlayLogTest` (moving, a move that fails), `CrashCopiesTest`, `IncidentCopiesTest` (copies across folders), `CampaignStoreTest` (save copies), `SessionCopyTest`.
- twopc `--here --mods-from ..\SOSDET`, three runs:
  - `layout-1`, a new game saved at step 1200: `RESULT: PASS: 5 common hash steps, 0 differ`. Logs moved on both PCs, save copies beside the records, the host's reports holding the save only, the joining PC's log and stream in the host's logs. No session copy: the autopilot ends the process, which led to `SessionCopy`.
  - `layout-2`, a resume saved again, a crash file planted: `RESULT: PASS: 4 common hash steps, 0 differ`. The crash file copied once, the second save's copies, the markers naming the right logs.
  - `layout-3`, a short resume: `RESULT: PASS: 1 common hash steps, 0 differ`; both PCs made the last session's copy at the start.
- After the runs, by build and unit tests only: delayed session copies are dated when made (a mapped file's own date is its creation's); a crash file that can't be copied no longer stops the rest; the tools' log and record paths.
- The owner's own folder was sorted by hand into this layout on 2026-11-29 (567 files moved, nothing deleted); 12 session logs that name no save stay in `logs\`.

## Open

- Not seen in a game: Exit to menu, where the session copy is made at the end itself; real Steam; a joining PC's record reaching the host (the runs ended while its save was still on its way).
- Left as it is (review nits): the save copies are capped per campaign, not across campaigns (80 MB a campaign at most); `sent.txt` is read only from its new place, so a PC whose move couldn't finish sends its last week's crash files once more.
