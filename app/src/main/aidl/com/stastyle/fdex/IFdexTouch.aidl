package com.stastyle.fdex;

/** The touchpad's side of the touchscreen the service reads for it (see TouchScreen). */
oneway interface IFdexTouch {
    /**
     * The fingers on the screen after a change, as x0, y0, x1, y1, …: fractions of the screen's
     * width and height in its natural orientation. Empty once the last finger lifts.
     */
    void fingers(in float[] xy) = 1;
}
