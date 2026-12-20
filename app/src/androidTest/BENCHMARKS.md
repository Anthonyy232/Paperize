# Paperize performance checks

Run the benchmarks on a disposable emulator or test device. They create and remove their own Room databases and images. They do not set the system wallpaper. The six benchmark methods skip themselves during normal instrumentation runs.

With Java 17, the Android SDK and one connected device, build and install the debug APKs from the project root.

```powershell
.\gradlew.bat testDebugUnitTest lintDebug assembleDebug assembleDebugAndroidTest
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
$runner = "com.anthonyla.paperize.test/androidx.test.runner.AndroidJUnitRunner"
adb shell am instrument -w $runner
```

Run each workload separately to isolate process memory. Use the same device, build type, sample count and workload on both revisions. Let the build finish before measuring. Every measurement has three warm-ups. Each command should report one passing test.

```powershell
$pkg = "com.anthonyla.paperize"
adb shell am instrument -w -e class "$pkg.data.repository.LibraryBenchmark" -e librarySize 50000 -e samples 5 $runner
adb logcat -d -s PaperizeBench:I
```

Use the process ID of the most recent benchmark to distinguish its log lines from previous runs. The default library case measures opening an album and its folder, refreshing unchanged metadata, restoring an existing item, and advancing ordered and shuffled queues. The queue checks also verify the number of stored rows and that both screens repeat the same sequence.

Add one of these arguments before `$runner` to isolate a different library workload.

| Argument | What it measures |
| --- | --- |
| `-e directOnly true` | First page of direct photos by date or name and reading all direct IDs from the database |
| `-e directImportOnly true` | Insert shuffled direct photos into an empty album, then re-import the same list into the populated album |
| `-e folderOnly true` | First page, fresh jump to the middle, repeated deep access and scrolling four adjacent pages |
| `-e shortcutOnly true` | Open a single-folder album before and after adding the same number of loose images to another album |
| `-e queueOnly true` | Building the filename queue, advancing it, restarting at the midpoint, wrapping, rebuilding independent screens, advancing synchronized screens, measuring queue storage, skipping a specific photo and restoring the front item |
| `-e skewOnly true` | Refilling Home when Lock still has 90% of its previous cycle |
| `-e editsOnly true` | Add and remove, undo, cover changes and removing then re-adding 10% of a folder |
| `-e importOnly true` | Import from prepared scan results, including ID generation and database writes |
| `-e refreshOnly true` | Unchanged refresh, then steady refresh after an insertion and an exclusion |
| `-e foldersOnly true` | Removing many folders, each containing one photo. Use 100 or 500 as the library size. |

The 8,000 and 50,000 image fixtures reflect scales reported in [issue 372](https://github.com/Anthonyy232/Paperize/issues/372) and [issue 205](https://github.com/Anthonyy232/Paperize/issues/205). Use 100 for a small collection. The metadata cases use generated document URIs and IDs. Run the selection, provider and graphics tests separately.

```powershell
adb shell am instrument -w -e class "$pkg.presentation.ScreenStateInstrumentedTest#selectionBenchmark" -e selectionSize 50000 -e samples 5 $runner
adb shell am instrument -w -e class "$pkg.data.source.DocumentAccessInstrumentedTest#scanBenchmark" -e scanSize 50000 -e samples 5 $runner
adb shell am instrument -w -e class "$pkg.data.source.DocumentAccessInstrumentedTest#thumbnailBenchmark" -e thumbnailWidth 300 -e samples 11 $runner
adb shell am instrument -w -e class "$pkg.service.image.WallpaperBitmapInstrumentedTest#staticRenderingBenchmark" -e renderWidth 1080 -e samples 11 $runner
adb shell am instrument -w -e class "$pkg.service.livewallpaper.renderer.LiveWallpaperShaderInstrumentedTest#liveRenderingBenchmark" -e renderWidth 1080 -e samples 11 $runner
adb logcat -d -s PaperizeBench:I
```

## Interpreting the numbers

- **Time** uses median elapsed microseconds. Process CPU is the mean per operation in milliseconds. Both include the work inside the measured block. Short operations can fall below timer resolution.
- **Memory** uses the median change in ART's allocated byte counter. ART updates that counter in chunks. Zero can mean a change below its resolution. `VmHWM` is peak resident memory for the whole test process, including setup. Decoded bitmap bytes are separate from ART allocations and GPU memory.
- **Storage** uses SQLite's page size multiplied by occupied pages. This excludes free pages, the write-ahead log, app installation and original photos.
- **Provider I/O** uses a local test provider. The thumbnail comparison disables Coil's memory cache and checks that the provider does not open the original. The logged file sizes describe the available payloads. A cloud provider controls actual network traffic.
- **Direct photos** use prepared metadata in both import cases. They time duplicate detection and writes at the repository boundary, excluding permissions and document queries. The `directOnly` log samples peak process memory after fixture creation, insertion, both page loads and the ID query. These are cumulative peaks.
- **Selection** uses `select-all-state` to time the action until the view model exposes all selected IDs. It waits for the previous frame before timing and excludes the subsequent redraw. `toggle-selected-pair` deselects and reselects one item on the UI thread. The original app already loaded every ID on album open. Paging postpones reading the full set until Select all, so compare opening and selecting together as well as separately.
- **Two screens** compares `pair-redecode` with `pair-reuse` in the same build. Both prepare a Fill photo for unmodified Home and 40% darkening on Lock, without scrolling or adaptive brightness. The second case reuses the decoded bitmap after the Home step. Both exclude system installation.
- **Graphics** uses a generated 4032 × 3024 JPEG, a 20:9 portrait viewport and an offscreen OpenGL surface. The transition draws ten frames with a simulated clock. Draw timings include GPU completion. They exclude launcher behavior, system wallpaper installation and actual display timing.

The normal tests cover correctness independently of elapsed time. When investigating a regression, first reproduce it on the same device and check the affected workload's database, provider and rendering assertions.
