Unicode true
!include MUI2.nsh
Name "Echo-maps"
OutFile "..\..\out\Echo-maps-Installation.exe"
InstallDir "$PROGRAMFILES64\Echo-maps"
RequestExecutionLevel admin
SetCompressor /SOLID lzma
!define MUI_ICON "winres\maps.ico"
!define CLE "Software\Microsoft\Windows\CurrentVersion\Uninstall\Echo-maps"
!define MUI_WELCOMEPAGE_TITLE "Echo-maps"
!define MUI_WELCOMEPAGE_TEXT "La carte, les transports et les points relais. Echo-maps est libre, gratuite et sans publicité.$\r$\n$\r$\nClique sur Installer pour commencer."
!insertmacro MUI_PAGE_WELCOME
!insertmacro MUI_PAGE_INSTFILES
!define MUI_FINISHPAGE_RUN
!define MUI_FINISHPAGE_RUN_TEXT "Ouvrir Echo-maps"
!define MUI_FINISHPAGE_RUN_FUNCTION Ouvrir
!insertmacro MUI_PAGE_FINISH
!insertmacro MUI_UNPAGE_CONFIRM
!insertmacro MUI_UNPAGE_INSTFILES
!insertmacro MUI_LANGUAGE "French"

; Passe par l'explorateur pour ne pas ouvrir l'appli en administrateur.
Function Ouvrir
  Exec '"$WINDIR\explorer.exe" "$INSTDIR\echo-maps.exe"'
FunctionEnd

!macro Fermer
  nsExec::Exec 'taskkill /F /IM echo-maps.exe'
  Sleep 1000 ; Windows libère les fichiers un peu après
!macroend

Section
  SetShellVarContext all
  SetRegView 64
  !insertmacro Fermer
  SetOutPath "$INSTDIR"
  File "..\..\out\echo-maps.exe"
  File /oname=LICENCE.txt "..\LICENSE"
  WriteUninstaller "$INSTDIR\desinstaller.exe"
  CreateShortcut "$SMPROGRAMS\Echo-maps.lnk" "$INSTDIR\echo-maps.exe"
  CreateShortcut "$DESKTOP\Echo-maps.lnk" "$INSTDIR\echo-maps.exe"
  WriteRegStr HKLM "${CLE}" "DisplayName" "Echo-maps"
  WriteRegStr HKLM "${CLE}" "DisplayVersion" "${VERSION}"
  WriteRegStr HKLM "${CLE}" "DisplayIcon" "$INSTDIR\echo-maps.exe"
  WriteRegStr HKLM "${CLE}" "Publisher" "Echo-maps"
  WriteRegStr HKLM "${CLE}" "UninstallString" '"$INSTDIR\desinstaller.exe"'
SectionEnd

Section Uninstall
  SetShellVarContext all
  SetRegView 64
  !insertmacro Fermer
  Delete "$INSTDIR\echo-maps.exe"
  Delete "$INSTDIR\LICENCE.txt"
  Delete "$INSTDIR\desinstaller.exe"
  RMDir "$INSTDIR"
  Delete "$SMPROGRAMS\Echo-maps.lnk"
  Delete "$DESKTOP\Echo-maps.lnk"
  DeleteRegKey HKLM "${CLE}"
SectionEnd
