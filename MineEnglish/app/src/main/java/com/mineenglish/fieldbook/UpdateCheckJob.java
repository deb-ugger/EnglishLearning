package com.mineenglish.fieldbook;

import android.app.job.JobParameters;
import android.app.job.JobService;

public final class UpdateCheckJob extends JobService {
    private volatile JobParameters active;

    @Override public boolean onStartJob(JobParameters parameters) {
        active = parameters;
        AppUpdates.get(this).backgroundCheck(() -> active == parameters, message -> {
            if (active == parameters) {
                active = null;
                jobFinished(parameters, false);
            }
        });
        return true;
    }

    @Override public boolean onStopJob(JobParameters parameters) {
        active = null;
        return true;
    }
}
