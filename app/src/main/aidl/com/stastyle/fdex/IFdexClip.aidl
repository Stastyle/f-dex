package com.stastyle.fdex;

/** The app's side of the phone's clipboard the service watches for it (see IFdexDisplay#clipOn). */
oneway interface IFdexClip {
    /** Text the phone copied; never a sensitive clip, such as a password. */
    void clip(String text) = 1;
}
