### Reporting
Before you report something, read the reporting rules [here](https://github.com/FossifyOrg/General-Discussion#how-do-i-suggest-an-improvement-ask-a-question-or-report-an-issue) please.

### Contributing as a developer
Some instructions about code style and everything that has to be done to increase the chance of your code getting accepted can be found at the [General Discussion](https://github.com/FossifyOrg/General-Discussion#contribution-rules-for-developers) section. 

### Contributing as a non developer
In case you just want to for example improve a translation, you can find the way of doing it [here](https://github.com/FossifyOrg/General-Discussion#how-can-i-suggest-an-edit-to-a-file).

### FastGallery fork rules: what may enter the media DB (10-06-2026)
The fork keeps media rows for a long time (scan cache, album snapshots), so a wrong row is not fixed by the next launch
the way it is in stock Fossify. Two rules hold for every code path that writes media rows or serves them from the DB:

1. **Hidden folders never get rows.** Use `helpers/MediaVisibility` (stock Fossify's own `shouldFolderBeVisible` rule):
   with hidden items off, nothing from a dot folder, a folder with a `.nomedia` file in it or in any parent, or an
   excluded folder. Android's `Pictures/.thumbnails` cache must never show as photos.
2. **Rows carry the file's real dates, never the time the row was written.** Use `helpers/MediaDates`
   (MediaStore DATE_MODIFIED / DATE_TAKEN, else the file's mtime). Never `System.currentTimeMillis()`.

`helpers/DbRepair` purges rows that break rule 1 and fixes dates that break rule 2 on every full load.
`app/src/test/.../MediaVisibilityTest.kt` must pass before a release: `./gradlew testFossDebugUnitTest`.

### Nothing runs in the background (fast27, 11-23-2026)
Android kills a cached app that keeps receiving binder calls ("excessive binder traffic during cached") or keeps the
CPU busy. Rules for every screen:
- MediaStore observers (`SimpleActivity.registerFileUpdateListener`) come off when the last screen stops and go back on
  at the next start. Never register an observer that stays on while no screen is started.
- The album rescan in `MainActivity` stops between its steps once the screen is stopped and runs again on return.
- Grid thumbnails load through the screen's own Glide request manager (`thumbnailRequestManager`), so Glide pauses
  them in onStop; both grids call `stopScroll()` in onStop so a running fling cannot bind rows in the background.
- `MediaActivity.onTrimMemory` (TRIM_MEMORY_BACKGROUND) releases the preloader, the off screen rows and Glide's memory cache.
- The database is never closed in onDestroy: a query still running on another thread crashed on the closed pool.

### Album snapshot survives updates (fast26, 11-23-2026)
`helpers/DirSnapshot` draws the album grid in the first frame of a cold start. Its key must never carry the app's
version code again: until fast25 it did, so the first launch after every update showed an empty grid until the Room
query and the MediaStore scan finished. A build that changes which folders are visible bumps `DirSnapshot.VERSION`
instead (DbRepair also drops the snapshot whenever its purge changes rows).
