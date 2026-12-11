@echo off
cd /d "%~dp0"
call mvn test && start target\site\jacoco\index.html
