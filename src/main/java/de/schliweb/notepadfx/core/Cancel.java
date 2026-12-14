package de.schliweb.notepadfx.core;

import java.util.concurrent.CancellationException;

/** Stops work in the background. */
public final class Cancel {

    private volatile boolean asked;

    public void cancel() {
        asked = true;
    }

    public boolean isAsked() {
        return asked;
    }

    public void check() {
        if (asked) {
            throw new CancellationException();
        }
    }
}
