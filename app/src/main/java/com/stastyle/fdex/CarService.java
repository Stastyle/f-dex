package com.stastyle.fdex;

import android.content.Intent;

import androidx.annotation.NonNull;
import androidx.car.app.CarAppService;
import androidx.car.app.Screen;
import androidx.car.app.Session;
import androidx.car.app.SessionInfo;
import androidx.car.app.validation.HostValidator;

/**
 * F-Dex in Android Auto: DeX on the car's screen (see {@link CarScreen}).
 */
public final class CarService extends CarAppService {

    /**
     * Only Android Auto itself (and Android Automotive), signed by Google, may bind: whoever
     * binds gets DeX's picture and its touches.
     */
    @NonNull
    @Override
    public HostValidator createHostValidator() {
        return new HostValidator.Builder(getApplicationContext())
                .addAllowedHosts(androidx.car.app.R.array.hosts_allowlist_sample)
                .build();
    }

    @NonNull
    @Override
    public Session onCreateSession(@NonNull SessionInfo info) {
        return new Session() {
            @NonNull
            @Override
            public Screen onCreateScreen(@NonNull Intent intent) {
                return new CarScreen(getCarContext());
            }
        };
    }
}
