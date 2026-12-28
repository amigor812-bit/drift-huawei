package dev.drift.launcher;

import android.content.Intent;
import android.os.RemoteException;
import android.speech.RecognitionService;
import android.speech.SpeechRecognizer;

/**
 * Placeholder the assistant declaration asks for. It is not announced to other apps as a speech recognizer
 * (no intent filter) and always answers "client error"; Drift's own recognition does not go through it.
 */
public final class DriftRecognitionService extends RecognitionService {
    @Override protected void onStartListening(Intent recognizerIntent, Callback listener) {
        try {
            listener.error(SpeechRecognizer.ERROR_CLIENT);
        } catch (RemoteException ignored) {
            // the caller is gone
        }
    }

    @Override protected void onCancel(Callback listener) {}

    @Override protected void onStopListening(Callback listener) {}
}
