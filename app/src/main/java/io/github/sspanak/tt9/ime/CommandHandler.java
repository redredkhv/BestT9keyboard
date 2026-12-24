package io.github.sspanak.tt9.ime;

import io.github.sspanak.tt9.R;
import io.github.sspanak.tt9.commands.CmdCommandPalette;
import io.github.sspanak.tt9.commands.Command;
import io.github.sspanak.tt9.commands.CommandCollection;
import io.github.sspanak.tt9.db.words.DictionaryLoader;
import io.github.sspanak.tt9.ime.modes.InputMode;
import io.github.sspanak.tt9.ime.modes.InputModeKind;
import androidx.annotation.NonNull;

import io.github.sspanak.tt9.languages.Language;
import io.github.sspanak.tt9.languages.LanguageCollection;
import io.github.sspanak.tt9.preferences.settings.SettingsStore;
import io.github.sspanak.tt9.languages.NaturalLanguage;
import io.github.sspanak.tt9.ui.UI;
import io.github.sspanak.tt9.util.Ternary;

abstract public class CommandHandler extends TextEditingHandler {
	private final CmdCommandPalette cmdPalette = new CmdCommandPalette();


	@Override
	protected Ternary onBack() {
		if (cmdPalette.hideCommandPalette(getFinalContext())) {
			return Ternary.TRUE;
		} else {
			return super.onBack();
		}
	}


	@Override
	protected boolean onNumber(int key, boolean hold, int repeat) {
		if (statusBar.isErrorShown()) {
			resetStatus();
		}

		if (!shouldBeOff() && mainView.isCommandPaletteShown()) {
			Command cmd = CommandCollection.getByHardKey(CommandCollection.COLLECTION_PALETTE, key);
			if (cmd.isAvailable(getFinalContext())) {
				cmd.run(getFinalContext());
			}
			return true;
		}

		return super.onNumber(key, hold, repeat);
	}


	@Override
	protected boolean navigateBack() {
		return cmdPalette.hideCommandPalette(getFinalContext()) || super.navigateBack();
	}


	// BestT9keyboard: a short message on the keyboard itself; toasts are easy to miss or hidden by the keyboard
	private final android.os.Handler temporaryStatusHandler = new android.os.Handler(android.os.Looper.getMainLooper());

	public void showTemporaryStatus(@androidx.annotation.NonNull String text) {
		temporaryStatusHandler.removeCallbacksAndMessages(null);
		statusBar.setTemporaryText(text, 3900);
		temporaryStatusHandler.postDelayed(this::resetStatus, 4000);
	}


	public void resetStatus() {
		if (mainView.isCommandPaletteShown()) {
			statusBar.setText(R.string.commands_select_command);
			statusBar.setAccessibilityText(R.string.commands_select_command);
		} else if (mainView.isTextEditingPaletteShown()) {
			statusBar.setText(R.string.commands_select_command);
			statusBar.setAccessibilityText(R.string.commands_select_command);
		} else {
			statusBar.setText(mInputMode);
			statusBar.setAccessibilityText(mInputMode);
		}
	}


	// ---------------- BestT9keyboard: dictionary download on mobile data ----------------
	private int lastDownloadPromptLanguage = -1;
	private long lastDownloadPromptTime = 0;

	/**
	 * When the dictionary of the current language is not in the app and must be downloaded over a
	 * mobile (metered) network, do not download it silently: switch to ABC, so the user can still
	 * type, and show "tap to download" in the status bar. Returns true when the automatic loading
	 * must be skipped. On Wi-Fi, or when the dictionary is bundled, returns false and the original
	 * automatic loading takes place.
	 */
	protected boolean promptDictionaryDownload() {
		if (mLanguage == null || !InputModeKind.isPredictive(mInputMode) || DictionaryLoader.isRunning()) {
			return false;
		}

		final io.github.sspanak.tt9.db.entities.WordFile file = new io.github.sspanak.tt9.db.entities.WordFile(this, mLanguage, getAssets());
		if (file.exists() || !isNetworkMetered()) {
			return false;
		}

		final Language language = mLanguage;
		final long now = System.currentTimeMillis();
		if (language.getId() == lastDownloadPromptLanguage && now - lastDownloadPromptTime < 5000) {
			return true;
		}
		lastDownloadPromptLanguage = language.getId();
		lastDownloadPromptTime = now;

		final String size = file.getFormattedSize();
		io.github.sspanak.tt9.db.DataStore.getLastLanguageUpdateTime(hash -> {
			if (hash != null && !hash.isEmpty()) {
				return; // already loaded
			}
			new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> showDictionaryDownloadPrompt(language, size));
		}, language);

		return true;
	}

	private void showDictionaryDownloadPrompt(@NonNull Language language, @NonNull String size) {
		if (mLanguage == null || mLanguage.getId() != language.getId()) {
			return;
		}

		setInputMode(InputMode.MODE_ABC); // the user can type while there is no dictionary
		statusBar.setText(
			getString(R.string.bt9_dictionary_tap_to_download, language.getName(), size),
			() -> {
				setInputMode(InputMode.MODE_PREDICTIVE);
				DictionaryLoader.load(this, settings, language);
			}
		);
	}

	private boolean isNetworkMetered() {
		android.net.ConnectivityManager connectivity = (android.net.ConnectivityManager) getSystemService(android.content.Context.CONNECTIVITY_SERVICE);
		return connectivity == null || connectivity.isActiveNetworkMetered();
	}
	// ---------------- /BestT9keyboard ----------------


	// ---------------- BestT9keyboard: editing a word ----------------
	// Holding "+" opens the word in ABC, where letters can be added, changed or deleted freely. Space or
	// OK saves the word to the dictionary and returns to the previous mode. The mode key returns to T9
	// without saving, and T9 continues the word from the letters typed.
	private int wordEditReturnMode = -1;

	public boolean isWordEditActive() {
		return wordEditReturnMode >= 0 && InputModeKind.isABC(mInputMode);
	}

	public boolean startWordEdit() {
		if (!allowedInputModes.contains(InputMode.MODE_ABC)) {
			return false;
		}
		final int returnMode = InputModeKind.isABC(mInputMode) ? InputMode.MODE_PREDICTIVE : mInputMode.getId();
		if (!InputModeKind.isABC(mInputMode)) {
			setInputMode(InputMode.MODE_ABC);
		}
		wordEditReturnMode = allowedInputModes.contains(returnMode) ? returnMode : InputMode.MODE_PREDICTIVE;
		showTemporaryStatus(getString(R.string.bt9_edit_word_hint));
		return true;
	}

	private boolean wordEditSaving = false;

	/** Space or OK: save the edited word and return to the previous mode. */
	public void finishWordEdit() {
		if (wordEditReturnMode >= 0) {
			wordEditSaving = true;
			try {
				setInputMode(wordEditReturnMode); // saves the word, see setInputMode()
			} finally {
				wordEditSaving = false;
			}
		}
	}

	public void cancelWordEdit() {
		wordEditReturnMode = -1;
	}

	/**
	 * Finishes the letter-by-letter editing of a word (holding "+"): keeps the word as shown, returns to
	 * the mode used before (T9) and, when "save" is true, saves the word to the dictionary.
	 */
	public boolean finishRecomposing(boolean save) {
		if (!InputModeKind.isRecomposing(mInputMode)) {
			return false;
		}

		suggestionOps.cancelDelayedAccept();
		suggestionOps.set(null);
		textField.finishComposingText();
		mInputMode.reset(); // its finish listener returns to the previous mode
		if (InputModeKind.isRecomposing(mInputMode)) {
			setInputMode(InputMode.MODE_PREDICTIVE); // no listener: go back to T9 anyway
		}

		if (save) {
			learnEditedWord();
		}
		return true;
	}


	/** Saves the word at the cursor to the dictionary; if it is already there, moves it up. */
	protected void learnEditedWord() {
		final io.github.sspanak.tt9.languages.Language language = mLanguage;
		if (language == null || language.isTranscribed()) {
			return;
		}

		final String word = textField.getSurroundingWord(language);
		if (word.length() < 2) {
			return;
		}

		io.github.sspanak.tt9.db.DataStore.put(result -> {
			if (result.statusCode() == io.github.sspanak.tt9.db.entities.AddWordResult.CODE_SUCCESS) {
				new android.os.Handler(android.os.Looper.getMainLooper()).post(
					() -> showTemporaryStatus(getString(R.string.add_word_success, word))
				);
			} else if (result.statusCode() == io.github.sspanak.tt9.db.entities.AddWordResult.CODE_WORD_EXISTS) {
				try {
					io.github.sspanak.tt9.db.DataStore.makeTopWord(language, word, language.getDigitSequenceForWord(word));
				} catch (Exception ignored) {}
			}
		}, language, word, true);
	}
	// ---------------- /BestT9keyboard ----------------


	public void setInputMode(int modeId) {
		if (!allowedInputModes.contains(modeId) && modeId != InputMode.MODE_RECOMPOSING) {
			return;
		}

		// BestT9keyboard: the mode key during a word edit goes back to T9 (not on to 123)
		if (wordEditReturnMode >= 0 && !wordEditSaving && modeId != InputMode.MODE_ABC && modeId != InputMode.MODE_RECOMPOSING) {
			modeId = wordEditReturnMode;
		}

		suggestionOps.cancelDelayedAccept();
		mInputMode.onAcceptSuggestion(suggestionOps.acceptIncomplete());
		resetKeyRepeat();

		// BestT9keyboard: leaving ABC after editing a word. With space or OK, the word is saved. With the
		// mode key, the word is not finished yet: nothing is saved and T9 continues it from the letters typed.
		boolean continueInT9 = false;
		if (wordEditReturnMode >= 0 && modeId != InputMode.MODE_ABC) {
			wordEditReturnMode = -1;
			if (wordEditSaving) {
				learnEditedWord();
			} else {
				continueInT9 = modeId == InputMode.MODE_PREDICTIVE;
			}
		}

		mInputMode = InputMode.getInstance(settings, mLanguage, inputType, textField, modeId);
		determineTextCase();

		if (modeId != InputMode.MODE_RECOMPOSING) {
			settings.saveInputMode(mInputMode.getId());
		}

		// update the UI
		getDisplayTextCase(mLanguage, mInputMode.getTextCase());
		setStatusIcon(mInputMode, mLanguage);
		statusBar.setText(mInputMode);
		statusBar.setAccessibilityText(mInputMode);
		mainView.render();

		if (settings.isMainLayoutStealth() && !settings.isStatusIconEnabled()) {
			UI.toastShortSingle(this, mInputMode.getClass().getSimpleName(), mInputMode.toString());
		}

		if (continueInT9) {
			continueWordInT9(); // BestT9keyboard
		}
	}


	public void setLang(int langId) {
		if (!mEnabledLanguages.contains(langId)) {
			return;
		}

		suggestionOps.cancelDelayedAccept();
		stopVoiceInput();
		acceptPendingInput(); // BestT9keyboard: do not re-type the pending keys in the new language

		mLanguage = LanguageCollection.getLanguage(langId);
		validateLanguages();

		settings.setDefaultChars(mLanguage, false); // initialize default order, if missing
		((NaturalLanguage) mLanguage).updateKeyCharacters(settings); // and update the layout for 2..9 keys, if needed

		// for languages that do not have ABC or Predictive, make sure we remain in valid state
		mInputMode = InputMode
			.getInstance(settings, mLanguage, inputType, textField, determineInputModeId())
			.copy(mInputMode);

		if (mInputMode.isTyping()) {
			getSuggestions(0, null, this::onAfterLanguageChange);
		} else {
			onAfterLanguageChange();
		}

		if (InputModeKind.isPredictive(mInputMode) && !promptDictionaryDownload()) {
			DictionaryLoader.autoLoad(this, settings, mLanguage);
		}

		mindReader.setLanguage(mLanguage).seed(getFinalContext(), mLanguage);

		forceShowWindow();
	}


	private void onAfterLanguageChange() {
		getDisplayTextCase(mLanguage, mInputMode.getTextCase());
		setStatusIcon(mInputMode, mLanguage);
		statusBar.setText(mInputMode);
		statusBar.setAccessibilityText(mInputMode);
		suggestionOps.setLanguage(mLanguage);
		mainView.render();
		if (settings.isMainLayoutStealth() && !settings.isStatusIconEnabled()) {
			UI.toastShortSingle(this, mInputMode.getClass().getSimpleName(), mInputMode.toString());
		}
	}


	public boolean nextTextCase() {
		final String currentWord = !suggestionOps.isEmpty() && mInputMode.isTyping() ? suggestionOps.getCurrent() : "";

		if (!mInputMode.nextTextCase(currentWord, displayTextCase)) {
			return false;
		}

		mInputMode.skipNextTextCaseDetection();
		if (!InputModeKind.isRecomposing(mInputMode)) {
			settings.saveTextCase(mInputMode.getTextCase());
		}

		if (currentWord.isEmpty() && !suggestionOps.isEmpty()) {
			// if we have set the suggestions from a different source, e.g. Clipboard or MindReader,
			// they won't be in the InputMode's state, so adjust the list directly, without any specific rules
			suggestionOps.setTextCase(mLanguage, mInputMode.getTextCase());
			appHacks.setComposingText(suggestionOps.getCurrent());
			return true;
		} else if (currentWord.isEmpty() || (currentWord.length() == 1 && !Character.isAlphabetic(currentWord.charAt(0)))) {
			// if there are no suggestions, or they are special chars, we don't need to adjust their text case
			return true;
		}

		// if there are suggestions, we need to adjust their text case to acknowledge the change
		int currentSuggestionIndex = suggestionOps.getCurrentIndex();
		currentSuggestionIndex = suggestionOps.containsStem() ? currentSuggestionIndex - 1 : currentSuggestionIndex;

		suggestionOps.set(mInputMode.getSuggestions(), currentSuggestionIndex, mInputMode.containsGeneratedSuggestions());

		if (InputModeKind.isRecomposing(mInputMode)) {
			appHacks.setComposingTextPartsWithHighlightedJoining(mInputMode.getWordStem() + suggestionOps.getCurrent(), mInputMode.getRecomposingSuffix());
		} else {
			mindReader.setTextCase(mInputMode.getTextCaseRaw());
			suggestionOps.addGuesses(mindReader.getGuesses());
			appHacks.setComposingText(suggestionOps.getCurrent());
		}

		return true;
	}
}
