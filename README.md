# MH2p Spoiler Memory

Keeps the rear spoiler position across engine starts on Audi MH2p head units.

When you switch off the car with the spoiler extended, the spoiler control unit (J223) retracts it. With this mod, the head unit extends the spoiler again at the next start. If you switch off with the spoiler retracted, nothing happens.

Built on [LawPaul's MH2p SD ModKit](https://github.com/LawPaul/MH2p_SD_ModKit). The mod itself does no coding, no FEC change and no change to `lsd.jar`. It adds one jar to `/mnt/app/eso/hmi/lsd/jars/`.

## Supported firmware

Only `MH2p_ER_AUG35_P2711`. Written for an Audi A7 C8 (2019). The in-car test of version 1.0.0 is not complete yet.

The install script stops on any other firmware and installs nothing. The mod shadows one class of the HMI, and that class must match the firmware exactly.

## How it works

1. The mod watches the spoiler state, the spoiler button and the J223 message over the HMI's own DSI interface.
2. When you press the spoiler button and the spoiler reaches an end position within 10 s, the mod stores that position in `/mnt/ota/modkit/spoiler_memory.txt`.
3. Moves that J223 makes by itself (retract at switch-off, automatic mode at speed) do not change the stored position.
4. After a start, the first end position is J223's own. If the stored position is "extended" and the spoiler is retracted, the mod waits 3 s and sends one 150 ms button pulse. This is the same signal as a short tap on the button.

### Safety

- At most one pulse after each start.
- No pulse when J223 reports a message (for example thermal protection or misuse protection) or when the state is not "retracted".
- The release signal is always sent after the press signal, also when the press call fails.
- Any error in the mod is caught and logged. The stock spoiler function stays as it is.
- The log is `/mnt/ota/modkit/Logs/spoiler_memory.log`, capped at 256 KB. The ModKit copies it to `Logs/` on the SD card at each install run.

### Known limits

- If the spoiler menu is open while the mod extends the spoiler, the spoiler switch keeps showing "retracted". Close and open the menu again to see the correct state. The stock screen does not redraw while it is open when the spoiler moves without a press on that switch.

## Install

1. Download `mh2p-spoiler-memory-<version>-AUG35-P2711.zip` from the Releases page.
2. Unzip it to the root of an SD card. The root must contain `Data`, `Meta`, `Mods` and `Logs`.
3. Run the card as a software update from SD, as the [ModKit](https://github.com/LawPaul/MH2p_SD_ModKit) describes.
4. Check `Logs/SpoilerMemory.log` on the card. It must contain `SpoilerMemory.jar installed`.
5. Extend the spoiler with the button, switch off, then start again. `Logs/spoiler_memory.log` (copied at the next ModKit run) shows `restore result: state=EXTENDED` when the restore worked.

You can add other ModKit mods to `Mods/` on the same card. The ModKit runs `install.sh` of every folder in `Mods/` at each run.

## Uninstall

1. Put an empty file `uninstall.txt` in `Mods/SpoilerMemory/`.
2. Run the ModKit update from the SD card again.

This removes the jar and the stored position.

## Build from source

The release contains one patched Audi class. To build it yourself you need `lsd.jar` from your own unit (`/mnt/app/eso/hmi/lsd/lsd.jar`).

```sh
./build.sh /path/to/lsd.jar
```

Needs JDK 17 or newer, `python3`, `curl`, `zip`, `unzip` and `shasum`. The script:

1. Downloads ASM 9.7 and LawPaul's ModKit at a pinned commit, and checks their hashes.
2. Checks that the stock manager class matches AUG35 P2711.
3. Compiles the mod for class version 48 (the J9 VM on the unit).
4. Adds one call (`SpoilerMemory.attach(this)`) to the end of the constructor of `DrivingCharacteristicsSpoilerAccessManager`, and checks that this is the only change.
5. Runs the state machine tests and a load test with `-Xverify:all`.
6. Writes the card zip to `dist/`.

GitHub Actions runs the same build on every push. [release-please](https://github.com/googleapis/release-please) keeps a release pull request open, built from `feat:` and `fix:` commits. Merging it tags the release, updates `CHANGELOG.md` and `version.txt`, and the build attaches the card zip.

## Licence

[CC BY-NC-SA 4.0](LICENSE), the same as the ModKit it is built on. Not for commercial use.

The card zip contains the ModKit `Data/` and `Meta/` folders without changes, © LawPaul, with their licence in `LICENSE-ModKit.md`.

Use at your own risk. This project has no connection to Audi AG or the Volkswagen Group.
