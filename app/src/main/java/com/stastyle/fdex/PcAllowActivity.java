package com.stastyle.fdex;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;

/**
 * "Allow 192.168.1.20 to control DeX?" over whatever is on screen, when a computer typed the
 * right PIN. Not over the lock screen: a phone left on a desk cannot be let in by anyone passing
 * the computer. Closing it without an answer leaves the question in the notification.
 */
public final class PcAllowActivity extends Activity implements PcController.Listener {

    private PcController pc;
    private AlertDialog dialog;
    private String shownFor;

    static Intent intent(Context c) {
        return new Intent(c, PcAllowActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        pc = PcController.get(this);
    }

    @Override
    protected void onStart() {
        super.onStart();
        pc.addListener(this);
        onPcStateChanged(pc.state());
    }

    @Override
    protected void onStop() {
        pc.removeListener(this);
        super.onStop();
    }

    @Override
    public void onPcStateChanged(PcController.State state) {
        String address = pc.askingAbout();
        if (address == null) {
            // Answered in the notification, timed out, or the computer left.
            if (!isFinishing()) finish();
            return;
        }
        if (address.equals(shownFor) && dialog != null && dialog.isShowing()) return;
        if (dialog != null) dialog.dismiss();
        shownFor = address;
        dialog = new AlertDialog.Builder(this)
                .setIcon(R.drawable.ic_computer)
                .setTitle(getString(R.string.pc_ask_title, address))
                .setMessage(R.string.pc_ask_message)
                .setPositiveButton(R.string.pc_allow, (d, w) -> answer(true))
                .setNegativeButton(R.string.pc_deny, (d, w) -> answer(false))
                .setOnCancelListener(d -> finish())
                .create();
        dialog.setCanceledOnTouchOutside(false);
        dialog.show();
    }

    private void answer(boolean allow) {
        pc.answer(allow);
        finish();
    }

    @Override
    protected void onDestroy() {
        if (dialog != null) dialog.dismiss();
        super.onDestroy();
    }
}
