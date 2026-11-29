; Inno Setup script for Signum.
; Build with desktop\installer\build.ps1 (publishes the app, then compiles this).
; Get Inno Setup from https://jrsoftware.org/isdl.php

#define AppName "Signum"
#ifndef AppVersion
  #define AppVersion "1.0.0"
#endif
#define AppExe "Signum.exe"
#define Publisher "AemiliusXIV"
#define RepoUrl "https://github.com/AemiliusXIV/Signum"
; Must match Program.cs.
#define AppMutexName "Signum.SingleInstance"
#ifndef PublishDir
  #define PublishDir "..\Tempus.Desktop\bin\Release\net10.0-windows10.0.19041.0\win-x64\publish"
#endif

[Setup]
AppId={{67BF4E09-15A7-4655-B779-DD17E783057F}
AppName={#AppName}
AppVersion={#AppVersion}
AppPublisher={#Publisher}
AppPublisherURL={#RepoUrl}
; Per-user install: no admin, no UAC prompt. {autopf} becomes %LocalAppData%\Programs here.
PrivilegesRequired=lowest
DefaultDirName={autopf}\{#AppName}
DefaultGroupName={#AppName}
DisableProgramGroupPage=yes
UninstallDisplayIcon={app}\{#AppExe}
UninstallDisplayName={#AppName}
OutputDir=..\..\dist\installer
OutputBaseFilename=Signum-Setup-{#AppVersion}
SetupIconFile=..\Tempus.Desktop\Assets\app.ico
; Top-right of every page, one per display scale.
WizardSmallImageFile=corner-55.bmp,corner-64.bmp,corner-83.bmp,corner-110.bmp,corner-138.bmp
LicenseFile=..\..\LICENSE
VersionInfoVersion={#AppVersion}.0
VersionInfoProductName={#AppName}
VersionInfoProductVersion={#AppVersion}
VersionInfoCompany={#Publisher}
VersionInfoDescription={#AppName} Setup
VersionInfoCopyright=Copyright (c) 2026 {#Publisher}
Compression=lzma2
SolidCompression=yes
WizardStyle=modern
; No AppMutex: Setup would complain about the running copy on its first page. PrepareToInstall
; closes it instead, once Install is clicked, which also stops the sync engine cleanly.
CloseApplications=no
RestartApplications=no
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible

[Files]
; Self-contained publish: the exe (no .NET needed on the PC), the sync engine beside it,
; and every licence text.
Source: "{#PublishDir}\{#AppExe}"; DestDir: "{app}"; Flags: ignoreversion
Source: "{#PublishDir}\engine\*"; DestDir: "{app}\engine"; Flags: ignoreversion recursesubdirs
Source: "{#PublishDir}\licenses\*"; DestDir: "{app}\licenses"; Flags: ignoreversion recursesubdirs
Source: "{#PublishDir}\LICENSE.txt"; DestDir: "{app}"; Flags: ignoreversion
Source: "{#PublishDir}\NOTICE.txt"; DestDir: "{app}"; Flags: ignoreversion

[Icons]
Name: "{group}\{#AppName}"; Filename: "{app}\{#AppExe}"
Name: "{group}\Uninstall {#AppName}"; Filename: "{uninstallexe}"
Name: "{autodesktop}\{#AppName}"; Filename: "{app}\{#AppExe}"; Tasks: desktopicon

[Tasks]
Name: "startupwin"; Description: "Start {#AppName} with Windows (recommended)"; GroupDescription: "Startup:"
Name: "desktopicon"; Description: "Create a desktop shortcut"; GroupDescription: "Additional shortcuts:"; Flags: unchecked

[Run]
; The app writes its own start-with-Windows entry, so it matches the box in Settings.
; First install only: on any update (in-app or a newer setup run by hand) Inno re-ticks last time's tasks,
; which would undo turning it off in Settings.
Filename: "{app}\{#AppExe}"; Parameters: "--startup-on"; Tasks: startupwin; Check: IsFirstInstall; Flags: runhidden waituntilterminated
Filename: "{app}\{#AppExe}"; Description: "Start {#AppName} now"; Flags: nowait postinstall skipifsilent; Check: not WasRunning
; It was open before the update (or the in-app updater ran this), so it comes back by itself.
Filename: "{app}\{#AppExe}"; Parameters: "--tray"; Flags: nowait; Check: IsUpdate or WasRunning

[UninstallRun]
Filename: "{app}\{#AppExe}"; Parameters: "--uninstalling"; Flags: runhidden waituntilterminated; RunOnceId: "cleanup"

[Code]
function IsUpdate(): Boolean;
begin
  Result := Pos('/UPDATE', Uppercase(GetCmdTail())) > 0;
end;

function IsFirstInstall(): Boolean;
begin
  Result := WizardForm.PrevAppDir = '';
end;

var
  Running: Boolean;

{ Whether Setup closed a running copy, so it can start it again afterwards. }
function WasRunning(): Boolean;
begin
  Result := Running;
end;

{ Ask a running copy (installed, or an older loose copy) to close itself, the same as
  Exit in the tray, so the sync engine shuts down cleanly. Then wait for it to go. }
procedure CloseRunningCopy(Quitter: String);
var
  Tries: Integer;
  ResultCode: Integer;
begin
  if not CheckForMutexes('{#AppMutexName}') then Exit;
  Running := True;
  if FileExists(Quitter) then
    Exec(Quitter, '--quit', '', SW_HIDE, ewWaitUntilTerminated, ResultCode);
  Tries := 0;
  while CheckForMutexes('{#AppMutexName}') and (Tries < 300) do
  begin
    Sleep(100);
    Tries := Tries + 1;
  end;
  { Still there after 30 s means it's stuck. End it; the next start clears up a left-over engine. }
  if CheckForMutexes('{#AppMutexName}') then
  begin
    Exec(ExpandConstant('{sys}\taskkill.exe'), '/F /IM {#AppExe}', '', SW_HIDE, ewWaitUntilTerminated, ResultCode);
    Sleep(500);
  end;
end;

{ Only once Install is clicked, so opening Setup and cancelling leaves Signum running. The new exe
  understands --quit even when the running copy is an older one. }
function PrepareToInstall(var NeedsRestart: Boolean): String;
begin
  ExtractTemporaryFile('{#AppExe}');
  CloseRunningCopy(ExpandConstant('{tmp}\{#AppExe}'));
  Result := '';
end;

const
  RunningNote = '{#AppName} is open right now. Setup closes it when you click Install, ' +
    'and starts it again when it''s done.';

{ The Ready page says so too, right above the Install button. }
function UpdateReadyMemo(Space, NewLine, MemoUserInfoInfo, MemoDirInfo, MemoTypeInfo,
  MemoComponentsInfo, MemoGroupInfo, MemoTasksInfo: String): String;
begin
  Result := MemoDirInfo;
  if MemoTasksInfo <> '' then Result := Result + NewLine + NewLine + MemoTasksInfo;
  if CheckForMutexes('{#AppMutexName}') then Result := Result + NewLine + NewLine + RunningNote;
end;

function InitializeUninstall(): Boolean;
begin
  CloseRunningCopy(ExpandConstant('{app}\{#AppExe}'));
  Result := True;
end;

procedure CurUninstallStepChanged(CurUninstallStep: TUninstallStep);
begin
  if (CurUninstallStep = usPostUninstall) and (not UninstallSilent) then
  begin
    if MsgBox('Also remove Signum''s settings, artwork and this PC''s sync data?' + #13#10 + #13#10 +
              'That includes this PC''s pairing with your other devices. Your watch progress stays on ' +
              'your other devices either way.' + #13#10 + #13#10 +
              'Choose No to keep it, so everything is back as it was if you install Signum again.',
              mbConfirmation, MB_YESNO or MB_DEFBUTTON2) = IDYES then
    begin
      DelTree(ExpandConstant('{userappdata}\Signum'), True, True, True);
      // Artwork and its cache. Not the Programs folder next to it: that was the program, already gone.
      DelTree(ExpandConstant('{localappdata}\Signum'), True, True, True);
    end;
  end;
  { Installers an in-app update downloaded: never needed again, whatever the answer above. }
  if CurUninstallStep = usPostUninstall then
    DelTree(ExpandConstant('{%TEMP}\Signum-update'), True, True, True);
end;

{ The genuine-copy notice holds Next for a few seconds on a first install, so it gets read.
  Updates skip it: whoever is updating has seen it. }
function SetTimer(hWnd: LongWord; nIDEvent, uElapse: LongWord; lpTimerFunc: LongWord): LongWord;
  external 'SetTimer@user32.dll stdcall';
function KillTimer(hWnd: LongWord; uIDEvent: LongWord): BOOL;
  external 'KillTimer@user32.dll stdcall';

var
  NoticePage: TWizardPage;
  Countdown: Integer;
  TimerId: LongWord;

procedure StopCountdownTimer();
begin
  if TimerId <> 0 then KillTimer(0, TimerId);
  TimerId := 0;
  WizardForm.NextButton.Caption := SetupMessage(msgButtonNext);
end;

procedure ShowCountdown();
begin
  if Countdown > 0 then
  begin
    WizardForm.NextButton.Enabled := False;
    WizardForm.NextButton.Caption := Format('%s (%d)', [SetupMessage(msgButtonNext), Countdown]);
  end
  else
  begin
    StopCountdownTimer();
    WizardForm.NextButton.Enabled := True;
  end;
end;

procedure OnCountdownTick(Wnd: LongWord; Msg: LongWord; IdEvent: LongWord; Time: LongWord);
begin
  Countdown := Countdown - 1;
  ShowCountdown();
end;

{ An update: the version already here, from Setup's own uninstall entry ('' when it's a first install). }
function InstalledVersion(): String;
begin
  Result := '';
  if WizardForm.PrevAppDir = '' then Exit;
  if not RegQueryStringValue(HKCU, 'Software\Microsoft\Windows\CurrentVersion\Uninstall\{67BF4E09-15A7-4655-B779-DD17E783057F}_is1',
    'DisplayVersion', Result) then Result := '?';
end;

{ Updating keeps the shortcut and startup choices made the first time, so their page is skipped. }
function ShouldSkipPage(PageID: Integer): Boolean;
begin
  Result := (PageID = wpSelectTasks) and (WizardForm.PrevAppDir <> '');
end;

procedure CurPageChanged(CurPageID: Integer);
begin
  if (CurPageID = wpFinished) and (WizardForm.PrevAppDir <> '') then
    WizardForm.FinishedLabel.Caption := '{#AppName} has been updated to version {#AppVersion}.';
  if CurPageID = NoticePage.ID then
  begin
    if (Countdown > 0) and (TimerId = 0) then
      TimerId := SetTimer(0, 0, 1000, CreateCallback(@OnCountdownTick));
    ShowCountdown();
  end
  else if TimerId <> 0 then
    StopCountdownTimer(); { went Back: pause, carry on when the page shows again }
end;

procedure OpenRepo(Sender: TObject);
var ErrorCode: Integer;
begin
  ShellExec('open', '{#RepoUrl}', '', '', SW_SHOWNORMAL, ewNoWait, ErrorCode);
end;

procedure InitializeWizard();
var
  Page: TWizardPage;
  Body: TNewStaticText;
  Link: TNewStaticText;
begin
  if WizardForm.PrevAppDir <> '' then
    Page := CreateCustomPage(wpWelcome, 'Updating {#AppName}',
      'From version ' + InstalledVersion() + ' to {#AppVersion}.')
  else
    Page := CreateCustomPage(wpWelcome, 'Please read this first', 'Make sure you have a genuine copy');
  NoticePage := Page;
  if WizardForm.PrevAppDir = '' then Countdown := 5 else Countdown := 0;

  Body := TNewStaticText.Create(Page);
  Body.Parent := Page.Surface;
  Body.Left := 0;
  Body.Top := 0;
  Body.Width := Page.SurfaceWidth;
  Body.AutoSize := False;
  Body.WordWrap := True;
  { An update gets a one-line reminder; whoever is updating has read the full notice before. }
  if WizardForm.PrevAppDir <> '' then
  begin
    Body.Height := ScaleY(40);
    Body.Caption := '{#AppName} is always free, and only comes from:';
  end
  else
  begin
    Body.Height := ScaleY(150);
    Body.Caption :=
      '{#AppName} is free. It will never cost money.' + #13#10 + #13#10 +
      'If you paid for it, or downloaded it from anywhere other than the official page below, ' +
      'you don''t have a genuine copy. A build from another source could contain malware or quietly ' +
      'track what you watch. Please stop and get it from the official page instead.' + #13#10 + #13#10 +
      'The only official download is:';
  end;

  Link := TNewStaticText.Create(Page);
  Link.Parent := Page.Surface;
  Link.Left := 0;
  Link.Top := Body.Top + Body.Height + ScaleY(2);
  Link.AutoSize := True;
  Link.Caption := '{#RepoUrl}';
  Link.Cursor := crHand;
  Link.Font.Color := clHighlight;
  Link.Font.Style := [fsUnderline];
  Link.OnClick := @OpenRepo;

  if CheckForMutexes('{#AppMutexName}') then
  begin
    Body := TNewStaticText.Create(Page);
    Body.Parent := Page.Surface;
    Body.Left := 0;
    Body.Top := Link.Top + ScaleY(36);
    Body.Width := Page.SurfaceWidth;
    Body.AutoSize := False;
    Body.WordWrap := True;
    Body.Height := ScaleY(40);
    Body.Caption := RunningNote;
  end;
end;
