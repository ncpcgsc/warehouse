@echo off
set "PROJECT_DIR=%~dp0"
set "JAVA_HOME=%PROJECT_DIR%jre"
%JAVA_HOME%\bin\java -jar "%PROJECT_DIR%warehouse.jar" --server.port=8081
