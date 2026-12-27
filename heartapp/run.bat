@echo off
cd /d "%~dp0"
javac -cp lib\weka.jar -d out src\App.java || exit /b
java -cp "out;lib\weka.jar" App %*
pause
