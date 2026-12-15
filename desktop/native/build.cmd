@echo off

rem Builds xmbatrac.dll (the SND0 music decoder, and OGG Vorbis from stb_vorbis.c) with Visual Studio's C++ compiler, into the app's resources.

rem Run from a "x64 Native Tools Command Prompt for VS", or let this find vcvars64.bat itself.

setlocal

where cl >nul 2>nul && goto :build

for %%v in (18 2022 2019) do for %%e in (Community Professional Enterprise BuildTools) do (

  if exist "%ProgramFiles%\Microsoft Visual Studio\%%v\%%e\VC\Auxiliary\Build\vcvars64.bat" call "%ProgramFiles%\Microsoft Visual Studio\%%v\%%e\VC\Auxiliary\Build\vcvars64.bat" >nul & goto :build

  if exist "%ProgramFiles(x86)%\Microsoft Visual Studio\%%v\%%e\VC\Auxiliary\Build\vcvars64.bat" call "%ProgramFiles(x86)%\Microsoft Visual Studio\%%v\%%e\VC\Auxiliary\Build\vcvars64.bat" >nul & goto :build

)

echo Visual Studio C++ tools not found & exit /b 1

:build

set CPP=%~dp0..\..\app\src\main\cpp

set OUT=%~dp0..\src\main\resources\native

if not exist "%OUT%" mkdir "%OUT%"

cd /d "%TEMP%"

cl /nologo /O2 /EHsc /std:c++17 /LD /MT /w /D_USE_MATH_DEFINES /I"%~dp0shim" /I"%CPP%\shim" /I"%CPP%\at3_standalone" ^

  "%~dp0atrac_dll.cpp" "%CPP%\at3_standalone\atrac.cpp" "%CPP%\at3_standalone\atrac3.cpp" "%CPP%\at3_standalone\atrac3plus.cpp" ^

  "%CPP%\at3_standalone\atrac3plusdec.cpp" "%CPP%\at3_standalone\atrac3plusdsp.cpp" "%CPP%\at3_standalone\get_bits.cpp" ^

  "%CPP%\at3_standalone\compat.cpp" "%CPP%\at3_standalone\fft.cpp" "%CPP%\at3_standalone\mem.cpp" ^
  "%~dp0ogg_dll.c" ^

  /Fe:"%OUT%\xmbatrac.dll" /link /NOLOGO || exit /b 1

del "%OUT%\xmbatrac.lib" "%OUT%\xmbatrac.exp" 2>nul

echo Built %OUT%\xmbatrac.dll

