package dev.drift.launcher;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.service.voice.VoiceInteractionSession;

/** The system asked for the assistant: open Drift's assistant window and step aside. */
final class DriftSession extends VoiceInteractionSession {
    DriftSession(Context context) {
        super(context);
    }

    @Override public void onShow(Bundle args, int showFlags) {
        super.onShow(args, showFlags);
        Intent i = new Intent(getContext(), AssistantActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        try {
            getContext().startActivity(i);
        } catch (RuntimeException ignored) {
            // nothing more can be done from here
        }
        hide();
    }
}
