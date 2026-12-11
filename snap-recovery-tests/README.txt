Tests for the parts of Snapchat recovery that do not need an Android phone.

Needs: Java 17+ and the Kotlin compiler (kotlinc).
  kotlinc ../app/src/main/java/com/example/msgsaver/SnapMatcher.kt MatcherTest.kt -include-runtime -d mt.jar && java -jar mt.jar
  kotlinc RegexTest.kt -include-runtime -d rt.jar && java -jar rt.jar

MatcherTest: matches synthetic files to synthetic memories_history rows (time offsets, 2-second ZIP timestamps,
bursts of clips at the same second, deleted rows, files without a row, wrong-day and photo/video guards).
RegexTest: file-name, date and location parsing, and the GPS degree/minute/second conversion.
Photo editing (EXIF, overlay merging) and the ZIP/folder access need a real phone and cannot be tested here.
