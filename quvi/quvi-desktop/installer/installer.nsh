; What the Windows installer and uninstaller show, in the app's look: one small window in the console's light or dark ground, with
; the icon, the product's name, one line and a thin bar. electron-builder's one-click script stays as it is and is dressed through
; the macros it leaves for it (`nsis.include`); a silent run (every update) draws nothing of this and goes the way it went.
;
; ⚠ Three seams of electron-builder's own script are leaned on, besides its documented macros. test/installer.test.ts says when a
; new version of it has moved one:
;   - customCheckAppRunning runs right after SpiderBanner has drawn its own window, which is hidden there;
;   - the uninstaller's check64BitAndSetRegView runs before it asks with a system box, and is replaced so that the window asks instead;
;   - the uninstaller asks nothing when it is silent.
Unicode true
ManifestDPIAware true

!include "LogicLib.nsh"
!include "WinMessages.nsh"
!include "WinVer.nsh"
!include "getProcessInfo.nsh"
Var pid

; The console's colours (quring-web's tokens.css), which SetCtlColors takes only as literals.
!define Q_LIGHT_GROUND "FFFFFF"
!define Q_LIGHT_TEXT "333333"
!define Q_LIGHT_SECONDARY "666666"
!define Q_LIGHT_TRACK "F3F4F6"
!define Q_DARK_GROUND "1E1E1E"
!define Q_DARK_TEXT "D4D4D4"
!define Q_DARK_SECONDARY "A0A0A0"
!define Q_DARK_TRACK "2D2D30"
!define Q_BRAND "1785FF"

; In pixels at 100 %.
!define Q_WIDTH 420
!define Q_HEIGHT 156
!define Q_MARGIN 28
!define Q_ICON 48
!define Q_TEXT_LEFT 94

Var qDpi
Var qLook ; light, dark, or contrast: the person's own high contrast colours, which nothing here paints over
Var qPage
Var qControl

!macro qPx OUT PIXELS
  IntOp ${OUT} ${PIXELS} * $qDpi
  IntOp ${OUT} ${OUT} / 96
!macroend
!define qPx "!insertmacro qPx"

; Windows takes a colour as 0xBBGGRR.
!macro qColorRef OUT RGB
  IntOp ${OUT} 0x${RGB} & 0xFF
  IntOp ${OUT} ${OUT} << 16
  IntOp $R9 0x${RGB} & 0xFF00
  IntOp ${OUT} ${OUT} | $R9
  IntOp $R9 0x${RGB} >> 16
  IntOp ${OUT} ${OUT} | $R9
!macroend

!macro qPaint HWND ROLE
  ${If} $qLook == "dark"
    SetCtlColors ${HWND} ${Q_DARK_${ROLE}} ${Q_DARK_GROUND}
  ${ElseIf} $qLook == "light"
    SetCtlColors ${HWND} ${Q_LIGHT_${ROLE}} ${Q_LIGHT_GROUND}
  ${EndIf}
!macroend

; A static control on $qPage, its handle in $qControl. Text may hold an `&`: SS_NOPREFIX.
!macro qStatic STYLE TEXT X Y W H
  ${qPx} $R1 ${X}
  ${qPx} $R2 ${Y}
  ${qPx} $R3 ${W}
  ${qPx} $R4 ${H}
  System::Call 'user32::CreateWindowEx(i 0, t "STATIC", t "${TEXT}", i ${STYLE}|0x50000000, i R1, i R2, i R3, i R4, p $qPage, p 0, p 0, p 0) p .s'
  Pop $qControl
!macroend

!macro qHide ID
  GetDlgItem $R1 $HWNDPARENT ${ID}
  ShowWindow $R1 ${SW_HIDE}
!macroend

!macro qPlace HWND X Y W H
  ${qPx} $R1 ${X}
  ${qPx} $R2 ${Y}
  ${qPx} $R3 ${W}
  ${qPx} $R4 ${H}
  System::Call 'user32::SetWindowPos(p ${HWND}, p 0, i R1, i R2, i R3, i R4, i 0x14)' ; SWP_NOZORDER | SWP_NOACTIVATE
!macroend

!macro qFunctions UN
  Function ${UN}qLookNow
    System::Call 'user32::GetDC(p 0) p .R1'
    System::Call 'gdi32::GetDeviceCaps(p R1, i 90) i .R2' ; LOGPIXELSY
    System::Call 'user32::ReleaseDC(p 0, p R1)'
    StrCpy $qDpi $R2

    StrCpy $qLook "light"
    ClearErrors
    ReadRegDWORD $R1 HKCU "Software\Microsoft\Windows\CurrentVersion\Themes\Personalize" "AppsUseLightTheme"
    ${IfNot} ${Errors}
    ${AndIf} $R1 = 0
      StrCpy $qLook "dark"
    ${EndIf}
    ; HIGHCONTRAST { cbSize, dwFlags, lpszDefaultScheme }, SPI_GETHIGHCONTRAST
    System::Call '*(i 12, i 0, p 0) p .R1'
    System::Call 'user32::SystemParametersInfo(i 0x42, i 12, p R1, i 0) i .R2'
    System::Call '*$R1(i, i .R3, p)'
    System::Free $R1
    IntOp $R3 $R3 & 1
    ${If} $R2 <> 0
    ${AndIf} $R3 <> 0
      StrCpy $qLook "contrast"
    ${EndIf}
    ClearErrors
  FunctionEnd

  ; The window itself: its size, its place in the middle, its ground, and nothing of NSIS' own on it.
  Function ${UN}qWindow
    !insertmacro qHide 1
    !insertmacro qHide 2
    !insertmacro qHide 3
    !insertmacro qHide 1028
    !insertmacro qHide 1034
    !insertmacro qHide 1035
    !insertmacro qHide 1036
    !insertmacro qHide 1037
    !insertmacro qHide 1038
    !insertmacro qHide 1039
    !insertmacro qHide 1045
    !insertmacro qHide 1046
    !insertmacro qHide 1256

    ; WS_CAPTION | WS_SYSMENU | WS_MINIMIZEBOX | WS_CLIPCHILDREN, whatever SpiderBanner made of it
    System::Call 'user32::GetWindowLong(p $HWNDPARENT, i -16) i .R1'
    IntOp $R1 $R1 & 0x10000000 ; WS_VISIBLE stays as it is
    IntOp $R1 $R1 | 0x02CA0000
    System::Call 'user32::SetWindowLong(p $HWNDPARENT, i -16, i R1)'
    System::Call 'user32::GetWindowLong(p $HWNDPARENT, i -20) i .R2'

    ${qPx} $R3 ${Q_WIDTH}
    ${qPx} $R4 ${Q_HEIGHT}
    System::Call '*(i 0, i 0, i R3, i R4) p .R5'
    System::Call 'user32::AdjustWindowRectEx(p R5, i R1, i 0, i R2)'
    System::Call '*$R5(i .R1, i .R2, i .R3, i .R4)'
    IntOp $R3 $R3 - $R1
    IntOp $R4 $R4 - $R2
    System::Call 'user32::SystemParametersInfo(i 0x30, i 0, p R5, i 0)' ; SPI_GETWORKAREA
    System::Call '*$R5(i .R1, i .R2, i .R6, i .R7)'
    System::Free $R5
    IntOp $R1 $R1 + $R6
    IntOp $R1 $R1 - $R3
    IntOp $R1 $R1 / 2
    IntOp $R2 $R2 + $R7
    IntOp $R2 $R2 - $R4
    IntOp $R2 $R2 / 2
    System::Call 'user32::SetWindowPos(p $HWNDPARENT, p 0, i R1, i R2, i R3, i R4, i 0x34)' ; and SWP_FRAMECHANGED

    ; Windows 11 colours the title bar as the ground; Windows 10 makes it dark; an older one does neither.
    ${If} $qLook == "dark"
      System::Call 'dwmapi::DwmSetWindowAttribute(p $HWNDPARENT, i 20, *i 1, i 4)'
      !insertmacro qColorRef $R1 ${Q_DARK_GROUND}
      System::Call 'dwmapi::DwmSetWindowAttribute(p $HWNDPARENT, i 35, *i R1, i 4)'
    ${ElseIf} $qLook == "light"
      !insertmacro qColorRef $R1 ${Q_LIGHT_GROUND}
      System::Call 'dwmapi::DwmSetWindowAttribute(p $HWNDPARENT, i 35, *i R1, i 4)'
    ${EndIf}
    !insertmacro qPaint $HWNDPARENT TEXT
  FunctionEnd

  ; The icon, the product's name and one line (`$R8`), on $qPage.
  Function ${UN}qWords
    !insertmacro qPaint $qPage TEXT
    !insertmacro qStatic 0x243 "" ${Q_MARGIN} ${Q_MARGIN} ${Q_ICON} ${Q_ICON} ; SS_ICON | SS_REALSIZEIMAGE | SS_CENTERIMAGE
    !insertmacro qPaint $qControl TEXT
    ${qPx} $R1 ${Q_ICON}
    System::Call 'kernel32::GetModuleHandle(p 0) p .R2'
    System::Call 'user32::LoadImage(p R2, p 103, i 1, i R1, i R1, i 0) p .R3' ; the icon of this very program
    SendMessage $qControl ${STM_SETICON} $R3 0

    IntOp $R5 ${Q_WIDTH} - ${Q_TEXT_LEFT}
    IntOp $R5 $R5 - ${Q_MARGIN}
    !insertmacro qStatic 0x4080 "" ${Q_TEXT_LEFT} 28 $R5 26 ; SS_NOPREFIX | SS_ENDELLIPSIS
    SendMessage $qControl ${WM_SETTEXT} 0 "STR:${PRODUCT_NAME}"
    CreateFont $R1 "Malgun Gothic" 13 600
    SendMessage $qControl ${WM_SETFONT} $R1 1
    !insertmacro qPaint $qControl TEXT

    !insertmacro qStatic 0x80 "" ${Q_TEXT_LEFT} 56 $R5 40
    SendMessage $qControl ${WM_SETTEXT} 0 "STR:$R8"
    CreateFont $R1 "Malgun Gothic" 10 400
    SendMessage $qControl ${WM_SETFONT} $R1 1
    !insertmacro qPaint $qControl SECONDARY
  FunctionEnd

  ; The page NSIS fills while it works, `$R8` its line: only its bar is kept, flat and in the brand colour.
  Function ${UN}qWorking
    FindWindow $qPage "#32770" "" $HWNDPARENT
    Call ${UN}qWindow
    !insertmacro qPlace $qPage 0 0 ${Q_WIDTH} ${Q_HEIGHT}
    GetDlgItem $R1 $qPage 1006
    ShowWindow $R1 ${SW_HIDE}
    GetDlgItem $R1 $qPage 1016
    ShowWindow $R1 ${SW_HIDE}
    GetDlgItem $R1 $qPage 1027
    ShowWindow $R1 ${SW_HIDE}
    Call ${UN}qWords

    GetDlgItem $qControl $qPage 1004
    ${If} $qLook != "contrast"
      ; Without the system's theme the bar takes colours, and has an edge to take off.
      System::Call 'uxtheme::SetWindowTheme(p $qControl, w " ", w " ")'
      System::Call 'user32::GetWindowLong(p $qControl, i -20) i .R1'
      IntOp $R1 $R1 & 0xFFFDFDFF ; WS_EX_CLIENTEDGE | WS_EX_STATICEDGE
      System::Call 'user32::SetWindowLong(p $qControl, i -20, i R1)'
      System::Call 'user32::GetWindowLong(p $qControl, i -16) i .R1'
      IntOp $R1 $R1 & 0xFF7FFFFF ; WS_BORDER
      System::Call 'user32::SetWindowLong(p $qControl, i -16, i R1)'
      !insertmacro qColorRef $R1 ${Q_BRAND}
      SendMessage $qControl 0x409 0 $R1 ; PBM_SETBARCOLOR
      ${If} $qLook == "dark"
        !insertmacro qColorRef $R1 ${Q_DARK_TRACK}
      ${Else}
        !insertmacro qColorRef $R1 ${Q_LIGHT_TRACK}
      ${EndIf}
      SendMessage $qControl 0x2001 0 $R1 ; PBM_SETBKCOLOR
    ${EndIf}
    IntOp $R5 ${Q_WIDTH} - ${Q_MARGIN}
    IntOp $R5 $R5 - ${Q_MARGIN}
    !insertmacro qPlace $qControl ${Q_MARGIN} 110 $R5 6
  FunctionEnd
!macroend

!ifdef BUILD_UNINSTALLER
  !insertmacro qFunctions "un."
  Var qAsks ; 1: this window asks, in place of the system box

  UninstPage custom un.qAsk
  PageEx un.instfiles
    PageCallbacks "" un.qRemoving
    Caption " " ; the title bar goes on saying what it said
  PageExEnd

  Function un.qAsk
    Call un.qLookNow
    Call un.qWindow
    ; Where NSIS puts a page's own window. The buttons are the frame's, below it.
    GetDlgItem $R6 $HWNDPARENT 1018
    !insertmacro qPlace $R6 0 0 ${Q_WIDTH} 98
    nsDialogs::Create 1018
    Pop $qPage
    ${If} $qPage == "error"
      Abort
    ${EndIf}
    StrCpy $R8 "$(qAskRemove)"
    Call un.qWords

    IntOp $R5 ${Q_WIDTH} - ${Q_MARGIN}
    IntOp $R6 $R5 - 88
    GetDlgItem $R7 $HWNDPARENT 2
    !insertmacro qPlace $R7 $R6 98 88 30
    SendMessage $R7 ${WM_SETTEXT} 0 "STR:$(qCancel)"
    Call un.qButton
    ShowWindow $R7 ${SW_SHOW}
    IntOp $R6 $R6 - 96
    GetDlgItem $R7 $HWNDPARENT 1
    !insertmacro qPlace $R7 $R6 98 88 30
    SendMessage $R7 ${WM_SETTEXT} 0 "STR:$(qRemove)"
    Call un.qButton
    ShowWindow $R7 ${SW_SHOW}
    SendMessage $HWNDPARENT ${WM_NEXTDLGCTL} $R7 1 ; the keyboard is on [제거], as it was on the system box's first button
    nsDialogs::Show
  FunctionEnd

  Function un.qButton
    ; Dark buttons as Explorer has them. The app must say first that it takes them: SetPreferredAppMode(ForceDark), by number, since 1903.
    ${If} $qLook == "dark"
    ${AndIf} ${AtLeastBuild} 18362
      System::Call 'uxtheme::#135(i 2)'
      System::Call 'uxtheme::SetWindowTheme(p $R7, w "DarkMode_Explorer", p 0)'
    ${EndIf}
  FunctionEnd

  Function un.qRemoving
    StrCpy $R8 "$(qRemoving)"
    Call un.qWorking
  FunctionEnd
!else
  !insertmacro qFunctions ""
  !define MUI_PAGE_CUSTOMFUNCTION_SHOW qInstalling

  Function qInstalling
    Call qLookNow
    StrCpy $R8 "$(qInstalling)"
    Call qWorking
    ; Unseen until SpiderBanner has drawn its window over it and customCheckAppRunning has taken that away.
    System::Call 'user32::GetWindowLong(p $HWNDPARENT, i -20) i .R1'
    IntOp $R1 $R1 | 0x80000 ; WS_EX_LAYERED
    System::Call 'user32::SetWindowLong(p $HWNDPARENT, i -20, i R1)'
    System::Call 'user32::SetLayeredWindowAttributes(p $HWNDPARENT, i 0, i 0, i 2)'
  FunctionEnd
!endif

!macro customCheckAppRunning
  !ifndef BUILD_UNINSTALLER
    ${IfNot} ${Silent}
      ; NSIS' page is the first of the window's dialogs; any other is SpiderBanner's.
      StrCpy $R1 0
      ${Do}
        FindWindow $R1 "#32770" "" $HWNDPARENT $R1
        ${If} $R1 = 0
          ${Break}
        ${EndIf}
        ${If} $R1 <> $qPage
          ShowWindow $R1 ${SW_HIDE}
        ${EndIf}
      ${Loop}
        Call qWindow
      ShowWindow $qPage ${SW_SHOW}
      System::Call 'user32::SetLayeredWindowAttributes(p $HWNDPARENT, i 0, i 255, i 2)'
      System::Call 'user32::RedrawWindow(p $HWNDPARENT, p 0, p 0, i 0x185)' ; INVALIDATE | ERASE | ALLCHILDREN | UPDATENOW
    ${EndIf}
  !else
    ; Not while the window has yet to ask: customUnInstall comes back here.
    ${If} $qAsks != 1
  !endif
  !insertmacro IS_POWERSHELL_AVAILABLE
  !insertmacro _CHECK_APP_RUNNING
  !ifdef BUILD_UNINSTALLER
    ${EndIf}
  !endif
!macroend

!macro customHeader
  !insertmacro qLines

  !ifdef BUILD_UNINSTALLER
    !ifmacrondef check64BitAndSetRegView
      !error "electron-builder's uninstaller no longer has check64BitAndSetRegView: see installer.nsh"
    !endif
    !include "${PROJECT_DIR}/installer/askInWindow.nsh" ; a macro cannot be defined in a macro
  !endif
!macroend

!macro customUnInit
  ${If} $qAsks = 1
    SetSilent normal
  ${EndIf}
!macroend

!macro customUnInstall
  ${If} $qAsks = 1
    StrCpy $qAsks 0
    Call un.checkAppRunning
  ${EndIf}
!macroend

!macro qLines
  LangString qInstalling ${LANG_ENGLISH} "Installing. It opens by itself when it is done."
  LangString qInstalling ${LANG_KOREAN} "설치하고 있어요. 끝나면 저절로 열려요."
  !ifdef BUILD_UNINSTALLER
    LangString qAskRemove ${LANG_ENGLISH} "Remove it from this PC?"
    LangString qAskRemove ${LANG_KOREAN} "이 PC에서 제거할까요?"
    LangString qRemoving ${LANG_ENGLISH} "Removing."
    LangString qRemoving ${LANG_KOREAN} "제거하고 있어요."
    LangString qRemove ${LANG_ENGLISH} "Remove"
    LangString qRemove ${LANG_KOREAN} "제거"
    LangString qCancel ${LANG_ENGLISH} "Cancel"
    LangString qCancel ${LANG_KOREAN} "취소"
  !endif

  ; electron-builder's own Korean lines, said the way the app speaks.
  !pragma warning push
  !pragma warning disable 6030
  LangString appRunning ${LANG_KOREAN} "${PRODUCT_NAME} 앱이 켜져 있어요.$\n[확인]을 누르면 앱을 닫고 계속해요."
  LangString appCannotBeClosed ${LANG_KOREAN} "${PRODUCT_NAME} 앱을 닫지 못했어요.$\n앱을 직접 닫은 뒤 [다시 시도]를 눌러 주세요."
  !pragma warning pop
!macroend
