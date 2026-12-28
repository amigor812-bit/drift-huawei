package dev.drift.launcher;

import android.service.voice.VoiceInteractionService;

/**
 * Declares Drift as a digital assistant the user can pick in the phone's settings. All the work is done by
 * {@link DriftSession}, which opens {@link AssistantActivity} when the system asks for the assistant
 * (power-button long press, home long press, corner swipe, depending on the phone).
 */
public final class DriftInteractionService extends VoiceInteractionService {}
