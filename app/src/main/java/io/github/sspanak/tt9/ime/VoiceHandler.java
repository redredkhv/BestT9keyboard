package io.github.sspanak.tt9.ime;

import android.Manifest;
import android.view.KeyEvent;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import io.github.sspanak.tt9.R;
import io.github.sspanak.tt9.ime.modes.helpers.AutoTextCase;
import io.github.sspanak.tt9.ime.modes.helpers.Sequences;
import io.github.sspanak.tt9.ime.voice.VoiceInputError;
import io.github.sspanak.tt9.ime.voice.VoiceInputOps;
import io.github.sspanak.tt9.ui.dialogs.RequestPermissionDialog;
import io.github.sspanak.tt9.util.Logger;
import io.github.sspanak.tt9.util.Ternary;

abstract class VoiceHandler extends SuggestionHandler {
	private final static String LOG_TAG = VoiceHandler.class.getSimpleName();

	@Nullable private AutoTextCase autoTextCase;
	@NonNull protected VoiceInputOps voiceInputOps = new VoiceInputOps(this, null, null, null, null);
	@NonNull private String beforeSpeech = "";

	// BestT9keyboard: dictation goes on after short pauses, until the microphone is tapped again or
	// there is a long silence. When the recognizer stops after a pause, it is started again.
	private boolean voiceSessionActive = false;
	private boolean voiceSessionContinued = false;
	@NonNull private final android.os.Handler voiceRestartHandler = new android.os.Handler(android.os.Looper.getMainLooper());


	@Override
	protected void onInit() {
		super.onInit();

		voiceInputOps = new VoiceInputOps(
			this,
			this::onVoiceInputStarted,
			this::onVoiceInputStopped,
			this::onVoiceInputPartial,
			this::onVoiceInputError
		);
	}

	@Override
	protected Ternary onBack() {
		stopVoiceInput();
		return Ternary.FALSE; // we don't want to abort other operations, we just silently stop voice input
	}

	@Override
	protected boolean onNumber(int key, boolean hold, int repeat) {
		stopVoiceInput();
		return super.onNumber(key, hold, repeat);
	}

	// BestT9keyboard: typing on QWERTY stops the dictation too, like the number keys
	@Override
	public boolean onQwertyLetter(@NonNull String letter) {
		stopVoiceInput();
		return super.onQwertyLetter(letter);
	}


	/**
	 * Prevents Pound and Star keys from working as hotkeys when some function or panel is active.
	 * For example, it is confusing to change the language, open the settings or trigger some other function
	 * on, when the command palette is open or voice input is active. For this reason, we disable the Pound key
	 * and make the Star key stop voice input instead of navigating back.
	 */
	@Override
	public boolean onHotkey(int keyCode, boolean repeat, boolean validateOnly) {
		return switch (keyCode) {
			case KeyEvent.KEYCODE_STAR -> validateOnly || navigateBack();
			case KeyEvent.KEYCODE_POUND -> isFnPanelVisible(); // ignore the pound key when a function is active
			default -> false;
		};
	}


	protected boolean navigateBack() {
		if (!voiceInputOps.isListening()) {
			return false;
		}

		stopVoiceInput();
		return true;
	}


	public void toggleVoiceInput() {
		if (voiceSessionActive || voiceInputOps.isListening() || !voiceInputOps.isAvailable()) {
			stopVoiceInput();
			return;
		}

		voiceSessionActive = true;
		voiceSessionContinued = false;

		statusBar.setText(R.string.loading);
		suggestionOps.cancelDelayedAccept();
		mInputMode.onAcceptSuggestion(suggestionOps.acceptIncomplete());
		autoTextCase = new AutoTextCase(settings, new Sequences(), inputType);
		beforeSpeech = textField.getStringBeforeCursor();
		voiceInputOps.listen(mLanguage);
	}


	public void stopVoiceInput() {
		final boolean wasRestarting = voiceSessionActive && !voiceInputOps.isListening();
		voiceSessionActive = false;
		voiceRestartHandler.removeCallbacksAndMessages(null);
		if (wasRestarting) {
			resetStatus(); // stopped between two parts of the dictation
			if (!mainView.isCommandPaletteShown()) {
				mainView.render();
			}
		}

		if (voiceInputOps.isListening()) {
			statusBar.setText(R.string.voice_input_stopping);
			voiceInputOps.stop();
		}
	}


	private void onVoiceInputStarted() {
		if (!mainView.isCommandPaletteShown()) {
			mainView.render(); // disable the function keys
		}
		statusBar.setText(voiceInputOps);
	}


	private String autoCapitalize(String str) {
		if (autoTextCase == null || !settings.isAutoTextCaseOn(mInputMode)) {
			return str;
		}

		return autoTextCase.adjustParagraphTextCase(mLanguage, str, beforeSpeech, mInputMode.getTextCase(), inputType.determineTextCase());
	}


	/** The next part of the dictation needs a space after the previous one. */
	@NonNull private String joinWithPrevious(@Nullable String text) {
		if (text == null || text.isEmpty() || !voiceSessionContinued || beforeSpeech.isEmpty() || Character.isWhitespace(beforeSpeech.charAt(beforeSpeech.length() - 1))) {
			return text == null ? "" : text;
		}
		return " " + text;
	}


	private void onVoiceInputStopped(String text) {
		final boolean hasText = text != null && !text.trim().isEmpty();
		if (hasText) {
			onText(joinWithPrevious(autoCapitalize(text)), false);
		}

		// a pause, not the end: listen again
		if (voiceSessionActive && hasText) {
			voiceSessionContinued = true;
			beforeSpeech = textField.getStringBeforeCursor();
			voiceRestartHandler.removeCallbacksAndMessages(null);
			voiceRestartHandler.postDelayed(() -> {
				if (voiceSessionActive) {
					voiceInputOps.listen(mLanguage);
				}
			}, 150);
			return;
		}

		voiceSessionActive = false;
		resetStatus();
		 if (!mainView.isCommandPaletteShown()) {
			 mainView.render(); // re-enable the function keys
		 }
	}


	private void onVoiceInputPartial(String text) {
		textField.setComposingText(joinWithPrevious(autoCapitalize(text)), 1);
	}


	private void onVoiceInputError(VoiceInputError error) {
		if (!error.isStartTimeout() && !error.isLanguageMissing()) {
			voiceSessionActive = false; // a long silence or a real error ends the dictation
		}
		textField.finishComposingText(); // BestT9keyboard: keep the words recognized so far
		if (error.isStartTimeout()) {
			Logger.i(LOG_TAG, "Google SpeechRecognizer timed out. Enforcing alternative listening mode for the current session.");
			voiceInputOps.forceAlternativeInput(true).listen(mLanguage);
		} else if (error.isLanguageMissing() && voiceInputOps.enableOfflineMode(mLanguage, false)) {
			Logger.i(LOG_TAG, "Voice input package for language '" + mLanguage.getName() + "' is missing. Enforcing online mode for the current session.");
			voiceInputOps.listen(mLanguage);
		} else if (error.isIrrelevantToUser()) {
			Logger.i(LOG_TAG, "Ignoring voice input. " + error.debugMessage);
			resetStatus(); // re-enable the function keys
		} else {
			Logger.e(LOG_TAG, "Failed to listen. " + error.debugMessage);
			statusBar.setError(error.toString());
			if (error.isNoPermission()) {
				RequestPermissionDialog.show(this, Manifest.permission.RECORD_AUDIO);
			}
		}

		 if (!mainView.isCommandPaletteShown()) {
			 mainView.render(); // re-enable the function keys
		 }
	}
}
