@echo off
setlocal EnableExtensions DisableDelayedExpansion
rem Opt-in Windows build for checkouts where the bundled JDK cannot start WinRT or WiX.
rem LR_WINDOWS_HOME must point to a dedicated local directory with a full JDK 17 in jdk17.
for %%I in ("%~dp0..\toolchain") do set "TC=%%~fI"
if not defined LR_WINDOWS_HOME if exist "%TC%\windows-local-dir.txt" set /p "LR_WINDOWS_HOME="<"%TC%\windows-local-dir.txt"
if not defined LR_WINDOWS_HOME goto missing
set "JAVA_HOME=%LR_WINDOWS_HOME%\jdk17"
if not exist "%JAVA_HOME%\bin\jpackage.exe" goto missing
if not exist "%JAVA_HOME%\jmods\java.base.jmod" goto missing

rem Keep the project's Android signing key, Gradle cache and temporary files in the checkout.
set "ANDROID_HOME=%TC%\android-sdk"
set "ANDROID_SDK_ROOT=%ANDROID_HOME%"
set "ANDROID_USER_HOME=%TC%\guser\.android"
set "GRADLE_USER_HOME=%TC%\gradle-home"
set "USERPROFILE=%TC%\guser"
set "HOME=%USERPROFILE%"
set "TEMP=%TC%\tmp"
set "TMP=%TEMP%"
set "JAVA_TOOL_OPTIONS=%JAVA_TOOL_OPTIONS% -Duser.home="%USERPROFILE%" -Djava.io.tmpdir="%TMP%""
set "PATH=%JAVA_HOME%\bin;%ANDROID_HOME%\platform-tools;%PATH%"
for /d %%I in ("%TC%\tmp\python-*-embedded") do if exist "%%~fI\python3.exe" set "PATH=%%~fI;%PATH%"

pushd "%~dp0" || exit /b 1
call gradlew.bat --no-daemon "-Dorg.gradle.java.home=%JAVA_HOME%" "-PlrWindowsBuildRoot=%LR_WINDOWS_HOME%\build" %*
set "RESULT=%ERRORLEVEL%"
popd
exit /b %RESULT%

:missing
echo Set LR_WINDOWS_HOME to a local build directory containing jdk17, or put the absolute path in toolchain\windows-local-dir.txt. 1>&2
exit /b 2
