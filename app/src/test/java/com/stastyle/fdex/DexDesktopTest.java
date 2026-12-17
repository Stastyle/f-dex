package com.stastyle.fdex;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import java.util.Arrays;
import java.util.Collections;

import org.junit.Test;

public class DexDesktopTest {

    private static final String DESTROY_ANY =
            "12-17 13:30:16.694  8928  8928 I HoneySpace.HoneySpaceManagerImpl: destroySpace";
    private static final String DESTROY =
            "12-17 13:30:16.760  8928  8928 I HoneySpace.HoneySpaceManagerImpl: destroySpace() packageName=com.sec.android.app.launcher, key=DexSpace";
    private static final String CREATE_ANY =
            "12-17 13:30:21.148  8928  8928 I HoneySpace.HoneySpaceManagerImpl: createSpace";
    private static final String CREATE =
            "12-17 13:30:21.151  8928  8928 I HoneySpace.HoneySpaceManagerImpl: createSpace() packageName=com.sec.android.app.launcher, key=DexSpace";
    private static final String CURRENT =
            "12-17 13:30:21.380  8928  8928 I HoneySpace.HoneySpaceManagerImpl: getCurrentSpace() packageName=com.sec.android.app.launcher, key=DexSpace";

    @Test
    public void aRestartThatDropsTheDesktop() {
        assertEquals(true, DexDesktop.dropped(Arrays.asList("--------- beginning of main", DESTROY_ANY, DESTROY)));
    }

    @Test
    public void aRestartThatMakesIt() {
        assertEquals(false, DexDesktop.dropped(Arrays.asList(CREATE_ANY, CREATE, CURRENT)));
    }

    @Test
    public void theLastWordCounts() {
        assertEquals(false, DexDesktop.dropped(Arrays.asList(DESTROY_ANY, DESTROY, CREATE_ANY, CREATE)));
        assertEquals(true, DexDesktop.dropped(Arrays.asList(CREATE, CURRENT, DESTROY)));
    }

    @Test
    public void nothingSaid() {
        assertNull(DexDesktop.dropped(Collections.emptyList()));
        assertNull(DexDesktop.dropped(Arrays.asList(DESTROY_ANY, CREATE_ANY, CURRENT)));
    }
}
