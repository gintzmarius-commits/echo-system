Unicode true
!include MUI2.nsh
!include LogicLib.nsh
Name "Echo-system"
OutFile "..\out\Echo-system-Installation.exe"
InstallDir "$PROGRAMFILES64\Echo-system"
RequestExecutionLevel admin
SetCompressor /SOLID lzma
!define MUI_ICON "winres\echo-system.ico"
!define CLE "Software\Microsoft\Windows\CurrentVersion\Uninstall\Echo-system"
!define NAV "Software\Clients\StartMenuInternet\Echo-navigateur"
!define MUI_WELCOMEPAGE_TITLE "Echo-system"
!define MUI_WELCOMEPAGE_TEXT "Cette suite installe Echo-system, Messages, Contacts, Téléphone, Fichiers, Galerie et Navigateur for Windows.$\r$\n$\r$\nClique sur Installer pour commencer."
!insertmacro MUI_PAGE_WELCOME
!insertmacro MUI_PAGE_INSTFILES
!define MUI_FINISHPAGE_RUN
!define MUI_FINISHPAGE_RUN_TEXT "Ouvrir Echo-system"
!define MUI_FINISHPAGE_RUN_FUNCTION Ouvrir
!insertmacro MUI_PAGE_FINISH
!insertmacro MUI_UNPAGE_CONFIRM
!insertmacro MUI_UNPAGE_INSTFILES
!insertmacro MUI_LANGUAGE "French"

; Passe par l'explorateur pour ne pas ouvrir l'appli en administrateur.
Function Ouvrir
  Exec '"$WINDIR\explorer.exe" "$INSTDIR\echo-system.exe"'
FunctionEnd

!macro Fermer
  nsExec::Exec 'taskkill /F /IM echo-system.exe'
  nsExec::Exec 'taskkill /F /IM messages.exe'
  nsExec::Exec 'taskkill /F /IM contacts.exe'
  nsExec::Exec 'taskkill /F /IM telephone.exe'
  nsExec::Exec 'taskkill /F /IM fichiers.exe'
  nsExec::Exec 'taskkill /F /IM galerie.exe'
  nsExec::Exec 'taskkill /F /IM navigateur.exe'
  nsExec::Exec 'taskkill /F /IM maps.exe'
  nsExec::Exec 'taskkill /F /IM echo-mains-libres.exe'
  Sleep 1500 ; Windows libère les fichiers un peu après
!macroend
!macro OubliePareFeu
  nsExec::Exec 'netsh advfirewall firewall delete rule name="Echo-system"'
!macroend

Section
  SetShellVarContext all
  SetRegView 64
  !insertmacro Fermer
  SetOutPath "$INSTDIR"
  ${If} ${FileExists} "$INSTDIR\maps.exe" ; jusqu'à la 0.11, Echo-maps était dans la suite : c'est maintenant une appli à part (maps/pc)
    Delete "$INSTDIR\maps.exe"
    Delete "$SMPROGRAMS\Echo-maps.lnk"
    Delete "$DESKTOP\Echo-maps.lnk"
    ${If} ${FileExists} "$PROGRAMFILES64\Echo-maps\echo-maps.exe" ; déjà installée : ses raccourcis portent le même nom
      CreateShortcut "$SMPROGRAMS\Echo-maps.lnk" "$PROGRAMFILES64\Echo-maps\echo-maps.exe"
      CreateShortcut "$DESKTOP\Echo-maps.lnk" "$PROGRAMFILES64\Echo-maps\echo-maps.exe"
    ${EndIf}
  ${EndIf}
  File "..\out\echo-system.exe"
  File "..\out\messages.exe"
  File "..\out\contacts.exe"
  File "..\out\telephone.exe"
  File "..\out\fichiers.exe"
  File "..\out\galerie.exe"
  File "..\out\navigateur.exe"
  WriteUninstaller "$INSTDIR\desinstaller.exe"
  CreateShortcut "$SMPROGRAMS\Echo-system.lnk" "$INSTDIR\echo-system.exe"
  CreateShortcut "$SMPROGRAMS\Messages for Windows.lnk" "$INSTDIR\messages.exe"
  CreateShortcut "$SMPROGRAMS\Contacts for Windows.lnk" "$INSTDIR\contacts.exe"
  CreateShortcut "$SMPROGRAMS\Téléphone for Windows.lnk" "$INSTDIR\telephone.exe"
  CreateShortcut "$SMPROGRAMS\Fichiers for Windows.lnk" "$INSTDIR\fichiers.exe"
  CreateShortcut "$SMPROGRAMS\Galerie for Windows.lnk" "$INSTDIR\galerie.exe"
  CreateShortcut "$SMPROGRAMS\Navigateur for Windows.lnk" "$INSTDIR\navigateur.exe"
  CreateShortcut "$DESKTOP\Echo-system.lnk" "$INSTDIR\echo-system.exe"
  CreateShortcut "$DESKTOP\Messages for Windows.lnk" "$INSTDIR\messages.exe"
  CreateShortcut "$DESKTOP\Contacts for Windows.lnk" "$INSTDIR\contacts.exe"
  CreateShortcut "$DESKTOP\Téléphone for Windows.lnk" "$INSTDIR\telephone.exe"
  CreateShortcut "$DESKTOP\Fichiers for Windows.lnk" "$INSTDIR\fichiers.exe"
  CreateShortcut "$DESKTOP\Galerie for Windows.lnk" "$INSTDIR\galerie.exe"
  CreateShortcut "$DESKTOP\Navigateur for Windows.lnk" "$INSTDIR\navigateur.exe"
  WriteRegStr HKLM "Software\Microsoft\Windows\CurrentVersion\Run" "Echo-system" '"$INSTDIR\echo-system.exe" --noyau'
  ; Navigateur se propose pour ouvrir les liens. C'est Windows qui demande, et l'utilisateur qui choisit.
  WriteRegStr HKLM "Software\Classes\EchoNavigateur" "" "Page web"
  WriteRegStr HKLM "Software\Classes\EchoNavigateur\DefaultIcon" "" "$INSTDIR\navigateur.exe,0"
  WriteRegStr HKLM "Software\Classes\EchoNavigateur\shell\open\command" "" '"$INSTDIR\navigateur.exe" "%1"'
  WriteRegStr HKLM "${NAV}" "" "Navigateur for Windows"
  WriteRegStr HKLM "${NAV}\DefaultIcon" "" "$INSTDIR\navigateur.exe,0"
  WriteRegStr HKLM "${NAV}\shell\open\command" "" '"$INSTDIR\navigateur.exe"'
  WriteRegStr HKLM "${NAV}\Capabilities" "ApplicationName" "Navigateur for Windows"
  WriteRegStr HKLM "${NAV}\Capabilities" "ApplicationDescription" "Le navigateur d'Echo-system : tes onglets et tes favoris, sur le PC et sur le téléphone."
  WriteRegStr HKLM "${NAV}\Capabilities\URLAssociations" "http" "EchoNavigateur"
  WriteRegStr HKLM "${NAV}\Capabilities\URLAssociations" "https" "EchoNavigateur"
  WriteRegStr HKLM "${NAV}\Capabilities\StartMenu" "StartMenuInternet" "Echo-navigateur"
  WriteRegStr HKLM "Software\RegisteredApplications" "Echo-navigateur" "${NAV}\Capabilities"
  WriteRegStr HKLM "${CLE}" "DisplayName" "Echo-system"
  WriteRegStr HKLM "${CLE}" "DisplayVersion" "${VERSION}"
  WriteRegStr HKLM "${CLE}" "DisplayIcon" "$INSTDIR\echo-system.exe"
  WriteRegStr HKLM "${CLE}" "Publisher" "Echo-system"
  WriteRegStr HKLM "${CLE}" "UninstallString" '"$INSTDIR\desinstaller.exe"'
  ; Le téléphone doit pouvoir joindre le PC, mais seulement depuis le réseau local.
  !insertmacro OubliePareFeu
  nsExec::Exec 'netsh advfirewall firewall add rule name="Echo-system" dir=in action=allow program="$INSTDIR\echo-system.exe" profile=any remoteip=localsubnet'
!if /FileExists "..\out\mains-libres.msix"
  ; Le son des appels sur le PC. Sans lui, tout le reste marche.
  File /oname=echo-mains-libres.exe "..\out\mains-libres.exe" ; sans son paquet, il s'occupe quand même des écouteurs
  SetOutPath "$INSTDIR\pose" ; là, et pas dans le dossier temporaire de l'administrateur, pour que l'utilisateur puisse les lire
  File "..\out\mains-libres.msix"
  File "..\out\mains-libres.cer"
  File "mainslibres\poser.ps1"
  nsExec::ExecToLog '"$WINDIR\Sysnative\WindowsPowerShell\v1.0\powershell.exe" -NoProfile -ExecutionPolicy Bypass -File "$INSTDIR\pose\poser.ps1" -Dossier "$INSTDIR"'
  SetOutPath "$INSTDIR"
  RMDir /r "$INSTDIR\pose"
!endif
SectionEnd

Section Uninstall
  SetShellVarContext all
  SetRegView 64
  !insertmacro Fermer
  nsExec::Exec '"$INSTDIR\echo-system.exe" --rendre-bannieres'
  !insertmacro OubliePareFeu
  nsExec::Exec '"$WINDIR\Sysnative\WindowsPowerShell\v1.0\powershell.exe" -NoProfile -Command "Get-AppxPackage EchoSystem.MainsLibres -AllUsers | Remove-AppxPackage -AllUsers"'
  Delete "$INSTDIR\echo-system.exe"
  Delete "$INSTDIR\messages.exe"
  Delete "$INSTDIR\contacts.exe"
  Delete "$INSTDIR\telephone.exe"
  Delete "$INSTDIR\fichiers.exe"
  Delete "$INSTDIR\galerie.exe"
  Delete "$INSTDIR\navigateur.exe"
  Delete "$INSTDIR\echo-mains-libres.exe"
  Delete "$INSTDIR\pose.txt"
  Delete "$INSTDIR\desinstaller.exe"
  RMDir "$INSTDIR"
  Delete "$SMPROGRAMS\Echo-system.lnk"
  Delete "$SMPROGRAMS\Messages for Windows.lnk"
  Delete "$SMPROGRAMS\Contacts for Windows.lnk"
  Delete "$SMPROGRAMS\Téléphone for Windows.lnk"
  Delete "$SMPROGRAMS\Fichiers for Windows.lnk"
  Delete "$SMPROGRAMS\Galerie for Windows.lnk"
  Delete "$SMPROGRAMS\Navigateur for Windows.lnk"
  Delete "$DESKTOP\Echo-system.lnk"
  Delete "$DESKTOP\Messages for Windows.lnk"
  Delete "$DESKTOP\Contacts for Windows.lnk"
  Delete "$DESKTOP\Téléphone for Windows.lnk"
  Delete "$DESKTOP\Fichiers for Windows.lnk"
  Delete "$DESKTOP\Galerie for Windows.lnk"
  Delete "$DESKTOP\Navigateur for Windows.lnk"
  DeleteRegValue HKLM "Software\Microsoft\Windows\CurrentVersion\Run" "Echo-system"
  DeleteRegKey HKLM "Software\Classes\EchoNavigateur"
  DeleteRegKey HKLM "${NAV}"
  DeleteRegValue HKLM "Software\RegisteredApplications" "Echo-navigateur"
  DeleteRegKey HKLM "${CLE}"
SectionEnd
