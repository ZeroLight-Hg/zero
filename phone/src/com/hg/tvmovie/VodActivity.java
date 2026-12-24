package com.hg.tvmovie;

/**
 * v3.26 shell identity: the launcher activity class is named
 * VodActivity, the same simple name as the base TV activity
 * that is in the foreground when a spider shows its config/QR
 * dialog on TV (Home -> VodActivity -> category tap). Guard
 * spiders decide "当前壳子无法弹窗" inside their protected
 * payload; the visible differences between the TV shell that
 * can pop dialogs and the phone shell that could not were:
 * activity simple name (VodActivity vs PhoneActivity),
 * AppCompat host (fixed v3.23), and activity registration
 * channels (see Gateway.registerShellActivity and
 * com.github.catvod.Init). All UI/logic stays in
 * PhoneActivity; this subclass only carries the shell name.
 */
public class VodActivity extends PhoneActivity {
}
