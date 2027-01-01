; Taken in by installer.nsh, over the macro of the same name in electron-builder's common.nsh: the uninstaller calls it first of all.
!macroundef check64BitAndSetRegView
!macro check64BitAndSetRegView
  SetRegView 64
  ${GetParameters} $R0
  ClearErrors
  ${GetOptions} $R0 "/S" $R1
  ${If} ${Errors}
    ; Silent up to customUnInit, so that the system box is not shown.
    StrCpy $qAsks 1
    SetSilent silent
  ${EndIf}
  ClearErrors
!macroend
