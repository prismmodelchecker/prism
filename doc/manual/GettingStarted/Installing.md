# Installing PRISM

## Prerequisites

PRISM runs on Linux, Windows and macOS.
Pre-compiled binaries are available for 64-bit Linux (x86 and Arm), macOS (Apple silicon and Intel) and Windows (x86);
on other platforms, you can build PRISM from source.

You will need **Java**, version 11 or above.
To run binary versions of PRISM, you only need the Java Runtime Environment (JRE), not the full Java Development Kit (JDK).

To **compile** PRISM from source, you need the Java Development Kit (JDK), GNU make and a C/C++ compiler (e.g. gcc/g++).
For compilation under Windows, you will need Cygwin.

- [Windows installer](#windows)
- [Linux/macOS binaries](#binaries)
- [Compiling on Linux/macOS](#source)
- [Compiling on Windows](#cygwin)

<a id="windows"></a>
<a id="windows64"></a>
## Windows installer

If you don't yet have **Java**, install it, for example with the [Temurin installer](https://adoptium.net/temurin/releases).

**Install:**
To install PRISM on Windows, just run the self-extracting installer that you [downloaded](https://www.prismmodelchecker.org/download/) (e.g. `prism-X.Y-win64-x86-installer.exe`).
You do not need administrator privileges for this, just write-access to the directory chosen for installation.

**Run:**
If requested, the installer will place shortcuts to run PRISM on the desktop and/or start menu. If not, you can run PRISM by double-clicking the file `xprism.bat` (which may just appear as `xprism`) in the `bin` folder of your PRISM folder. If nothing happens, the most likely explanation is that Java is not installed or not in your path. To check, open a command prompt window, navigate to the PRISM directory, type `cd bin`, then `xprism.bat` and examine the resulting error.

You can also run the command-line version. From a command prompt window:

```shell
cd "c:\Program Files\prism-X.Y\bin"
prism ..\prism-examples\simple\dice\dice.prism
```

See the instructions within `bin\prism.bat` to allow it to be run from any location.

**Problems?** See "[Troubleshooting](Troubleshooting.md)".

<a id="binaries"></a>
## Linux/macOS binaries

We provide pre-compiled [binary distributions](https://www.prismmodelchecker.org/download/) for Linux and macOS
(if you have any problems running these, try compiling PRISM from source instead - see below for instructions).

**Install:**
To install a binary distribution, unpack the tarred/zipped PRISM distribution into a suitable location,
enter the directory and run the `install.sh` script, e.g.:

```shell
tar xfz prism-X.Y-linux64-x86.tar.gz
cd prism-X.Y-linux64-x86
./install.sh
```

On **macOS**, you may want to run the following,
to avoid [manually approving](https://support.apple.com/en-gb/102445) the integrity of the files:

```shell
xattr -d com.apple.quarantine lib/*lib
```

You do not need to be root to install PRISM.
The install script simply makes some small customisations to the launch scripts.
The PRISM distribution is self-contained and can be freely moved/renamed,
however if you do so you will need to re-run `./install.sh` afterwards.

**Run:**
To run PRISM, execute either `xprism` (for the graphical user interface)
or `prism` (for the command-line version), which are in the `bin` directory.
These scripts are designed to be run from anywhere and you can easily create symbolic links or aliases to them.

**Problems?** See "[Troubleshooting](Troubleshooting.md)".

<a id="source"></a>
## Compiling on Linux/macOS

To compile PRISM from source code, you will need:

- GNU make (sometimes called gmake)
- a C/C++ compiler (e.g. gcc/g++)
- a Java Development Kit, version 11 or above (type `javac -version` to check if you have it installed)

**Download:**
First, either unpack the [downloaded](https://www.prismmodelchecker.org/download/) source code distribution and enter the directory:

```shell
tar xfz prism-X.Y-src.tar.gz && cd prism-X.Y-src
```

or instead use the latest code from [GitHub](https://github.com/prismmodelchecker):

```shell
git clone https://github.com/prismmodelchecker/prism.git && cd prism
```

**Build:**
To compile, enter the `prism` subdirectory and run `make`:

```shell
cd prism
make
make test
```

The latter (optional) `make test` step will display `PASS` if the build worked and could be executed.

Scripts to install all dependencies and then compile (e.g. on a clean virtual machine)
are available:  [prism-install-ubuntu](https://raw.githubusercontent.com/prismmodelchecker/prism/master/prism/etc/scripts/prism-install-ubuntu) (for Ubuntu);
and [prism-install-fedora](https://raw.githubusercontent.com/prismmodelchecker/prism/master/prism/etc/scripts/prism-install-fedora) (for Fedora-based Linux, e.g. Amazon Linux).

**Run:**
To run PRISM, execute either `xprism` (for the graphical user interface)
or `prism` (for the command-line version), which are in the `bin` directory.
These scripts are designed to be run from anywhere and you can easily create symbolic links or aliases to them.

**Problems:**
For the build process to complete correctly, PRISM needs to be able to determine
your operating system (`OSTYPE`), machine architecture (`ARCH`) and the location of your Java distribution (`JAVA_DIR`).
These are normally detected automatically, but if there is a problem with any of these,
you will see an error message and will need to specify one or more of these manually, such as in these examples:

```shell
make OSTYPE=linux
make OSTYPE=linux ARCH=aarch64
make JAVA_DIR=/usr/lib/jvm/java-21-openjdk
```

To find your Java directory, type `which javac`: if it is `/usr/lib/jvm/java-21-openjdk/bin/javac`,
then your Java directory is `/usr/lib/jvm/java-21-openjdk`.
If `javac` is a symbolic link, use `ls -l` to find where it points.
Note that, even if you specify `JAVA_DIR` explicitly,
compilation still uses the version of `javac` that is in your path.
To override this, you can also specify a specific version by setting `JAVAC`.

For any other issues, see "[Troubleshooting](Troubleshooting.md)".

<a id="cygwin"></a>
## Compiling on Windows

The compilation of PRISM relies on a Unix-like environment.
On Windows, this can be achieved using the [Cygwin](https://www.cygwin.com/) development environment.
The compilation process uses the [MinGW-w64](https://www.mingw-w64.org/) libraries so that the final result is independent of Cygwin at run-time.
You need to install the following Cygwin packages
(or run the script [prism-install-windows.bat](https://raw.githubusercontent.com/prismmodelchecker/prism/master/prism/etc/scripts/prism-install-windows.bat) in a Command Prompt to automate this).

- `make`
- `mingw64-x86_64-gcc-g++`
- `binutils`
- `dos2unix`
- `git` (if you will pull source code from GitHub)
- `wget` (if you will pull source code from the web)

Then follow the same [compiling instructions](#source) given above
(in short: download and untar or pull via `git`, then run `make` from the `prism` subdirectory).
You can also use the script [prism-install-cygwin](https://raw.githubusercontent.com/prismmodelchecker/prism/master/prism/etc/scripts/prism-install-cygwin).
Always extract the source with `tar` within Cygwin, not with a Windows program, which may change line endings or file permissions.

If `make` cannot find Java, give its location in Cygwin form, in double quotes if it contains a space, e.g.:

```shell
make JAVA_DIR="/cygdrive/c/Program Files/Java/jdk-21"
```

If you use git to checkout the PRISM repository, we recommend that you use the version of git provided by Cygwin.
If you use a native Windows version of git, you may want to disable the Unix-to-Windows line-ending conversion, e.g. via

- `git config --global core.autocrlf false`

**Problems?** See "[Troubleshooting](Troubleshooting.md)".
