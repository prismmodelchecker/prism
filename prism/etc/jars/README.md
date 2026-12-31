Local (Gradle-based) management of dependent jars, kept in `lib`

To find dependencies and copy into `lib`:

* `gradle -p etc/jars syncLibs`

To see what changed:

* `git diff lib`

If any jar files are added, removed or renamed (e.g. by a new version), also update the lists of them
used by Eclipse, in `prism/.classpath` and `.classpath`.

To remove files in `lib` in order to re-run:

* `gradle -p etc/jars cleanLibs`

To print dependency tree:

* `gradle -p etc/jars dependencies --configuration runtimeClasspath`

