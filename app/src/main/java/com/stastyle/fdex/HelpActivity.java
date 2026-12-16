package com.stastyle.fdex;

import android.app.Activity;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

/** How it works: DeX on the phone, DeX on a TV, the touchpad, and what to do when something fails. */
public final class HelpActivity extends Activity {

    /** Title, text and icon of each section, in order. */
    private static final int[][] SECTIONS = {
            {R.string.help_dex_title, R.string.help_dex_text, R.drawable.ic_phone},
            {R.string.help_tv_title, R.string.help_tv_text, R.drawable.ic_tv},
            {R.string.help_touchpad_title, R.string.help_touchpad_text, R.drawable.ic_touchpad},
            {R.string.help_pc_title, R.string.help_pc_text, R.drawable.ic_computer},
            {R.string.help_car_title, R.string.help_car_text, R.drawable.ic_car},
            {R.string.help_trouble_title, R.string.help_trouble_text, R.drawable.ic_info},
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_help);
        findViewById(R.id.back).setOnClickListener(v -> finish());
        ViewGroup sections = findViewById(R.id.sections);
        for (int[] s : SECTIONS) {
            View section = getLayoutInflater().inflate(R.layout.help_section, sections, false);
            TextView title = section.findViewById(R.id.help_section_title);
            title.setText(s[0]);
            title.setCompoundDrawablesRelativeWithIntrinsicBounds(s[2], 0, 0, 0);
            ((TextView) section.findViewById(R.id.help_section_text)).setText(s[1]);
            sections.addView(section);
        }
    }
}
