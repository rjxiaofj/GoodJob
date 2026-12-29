@echo off
:: rjxiaofj · GoodJob · https://github.com/rjxiaofj/GoodJob
chcp 65001 >nul
if not defined JAVA_HOME (
  if exist "D:\Java\jdk-21\bin\java.exe" set "JAVA_HOME=D:\Java\jdk-21"
)
if defined JAVA_HOME set "PATH=%JAVA_HOME%\bin;%PATH%"
set "SERVER_ADDRESS=127.0.0.1"
set "JAVA_TOOL_OPTIONS=-Djdk.net.unixdomain.tmpdir=C:\Windows\Temp"
cd /d "%~dp0"
call gradlew.bat bootRun --console=plain
pause
