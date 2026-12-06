package io.github.sspanak.tt9.ime;

import android.inputmethodservice.InputMethodService;
import android.os.Handler;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.inputmethod.EditorInfo;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;

import io.github.sspanak.tt9.commands.CmdSuggestionNext;
import io.github.sspanak.tt9.commands.CmdSuggestionPrevious;
import io.github.sspanak.tt9.commands.Command;
import io.github.sspanak.tt9.db.DataStore;
import io.github.sspanak.tt9.db.words.DictionaryLoader;
import io.github.sspanak.tt9.hacks.InputType;
import io.github.sspanak.tt9.ime.helpers.CursorOps;
import io.github.sspanak.tt9.ime.helpers.InputConnectionAsync;
import io.github.sspanak.tt9.ime.helpers.InputModeValidator;
import io.github.sspanak.tt9.ime.helpers.SuggestionOps;
import io.github.sspanak.tt9.ime.helpers.TextField;
import io.github.sspanak.tt9.ime.helpers.TextSelection;
import io.github.sspanak.tt9.ime.mindreader.MindReader;
import io.github.sspanak.tt9.ime.modes.InputMode;
import io.github.sspanak.tt9.ime.modes.InputModeKind;
import io.github.sspanak.tt9.languages.Language;
import io.github.sspanak.tt9.languages.LanguageCollection;
import io.github.sspanak.tt9.languages.LanguageKind;
import io.github.sspanak.tt9.languages.NaturalLanguage;
import io.github.sspanak.tt9.preferences.settings.SettingsStore;
import io.github.sspanak.tt9.util.Text;
import io.github.sspanak.tt9.util.TextTools;
import io.github.sspanak.tt9.util.chars.Characters;

public abstract class TypingHandler extends KeyPadHandler {
	// internal settings/data
	@NonNull protected InputType inputType = new InputType(null, null);
	@NonNull protected TextField textField = new TextField(null, null, null);
	@NonNull protected TextSelection textSelection = new TextSelection(null, null);
	@NonNull protected SuggestionOps suggestionOps = new SuggestionOps(null, null, null, null, null, null, null, null, null, null);

	@NonNull protected CmdSuggestionNext cmdNextSuggestion = new CmdSuggestionNext();
	@NonNull protected CmdSuggestionPrevious cmdPreviousSuggestion = new CmdSuggestionPrevious();

	@Nullable private Handler shiftStateDebounceHandler;

	// input
	@NonNull protected ArrayList<Integer> allowedInputModes = new ArrayList<>();
	@NonNull protected InputMode mInputMode = InputMode.getInstance(null, null, null, null, InputMode.MODE_PASSTHROUGH);

	// language
	protected ArrayList<Integer> mEnabledLanguages;
	protected Language mLanguage;

	// output: suggestions
	abstract protected void onAcceptSuggestionsDelayed(String s);
	abstract protected void getSuggestions(double loadingId, @Nullable String currentWord, @Nullable Runnable onComplete);

	// output: mind-reading
	@NonNull protected final MindReader mindReader = new MindReader();
	abstract protected void autoCompleteOnNumber(double loadingId, @NonNull String[] surroundingChars, @Nullable String lastWord, int number);
	abstract protected void guessNextWord(@NonNull String[] surroundingText, @Nullable String lastWord);
	abstract protected boolean shouldAcceptGuessesOnNumber(int key);


	protected void createSuggestionBar() {
		suggestionOps = new SuggestionOps(this, settings, mainView, appHacks, inputType, textField, statusBar, this::onAcceptSuggestionsDelayed, this::onSuggestionTap, this::onSuggestionLongTap); // BestT9keyboard: QWERTY suggestions are handled separately
	}


	/** BestT9keyboard: true while handling a tap on the suggestion bar, false for the OK/Enter key. */
	protected boolean isSuggestionTap = false;

	private void onSuggestionTap() {
		if (!acceptQwertySuggestion()) {
			isSuggestionTap = true;
			try { onOK(); } finally { isSuggestionTap = false; }
		}
	}

	private void onSuggestionLongTap() {
		if (!acceptQwertySuggestion()) {
			isSuggestionTap = true;
			try { onOK(KeyEvent.KEYCODE_UNKNOWN); } finally { isSuggestionTap = false; }
		}
	}


	public boolean shouldBeOff() {
		return getCurrentInputConnection() == null || InputModeKind.isPassthrough(mInputMode);
	}


	@Override
	protected void onInit() {
		super.onInit();
		mindReader.setSettings(settings);
	}


	protected void cleanUp() {
		super.cleanUp();
		InputConnectionAsync.destroy();
		mindReader.destroy();
	}


	@Override
	protected boolean onStart(EditorInfo field, boolean restarting) {
		boolean restart = restarting || textField.equals(getCurrentInputConnection(), field);

		setInputField(field);

		// 1. In case we are back from Settings screen, update the language list
		// 2. If the connected app hints it is in a language different than the current one,
		// we try to switch.
		boolean languageChanged = determineLanguage();

		// ignore multiple calls for the same field, caused by requestShowSelf() -> showWindow(),
		// or weirdly functioning apps, such as the Qin SMS app
		if (restart && !languageChanged && appHacks.isRestartForbidden() && mInputMode.getId() == determineInputModeId()) {
			super.onStart(field, restarting);
			return false;
		}
		settings.setDefaultChars(mLanguage, false);
		((NaturalLanguage) mLanguage).updateKeyCharacters(settings);
		resetKeyRepeat();
		mInputMode = determineInputMode();
		determineTextCase();
		suggestionOps.set(null);

		// don't use surroundingText cache on start up
		final String[] surroundingText = textField.getSurroundingStringForAutoAssistance(settings, mInputMode);
		updateShiftState(surroundingText[0], false, false);
		mindReader
			.setLanguage(mLanguage)
			.seed(getFinalContext(), mLanguage)
			.setContext(mInputMode, mLanguage, surroundingText, null);

		return super.onStart(field, restarting);
	}


	protected void setInputField(EditorInfo field) {
		if (textField.equals(getCurrentInputConnection(), field)) {
			return;
		}

		InputMethodService context = field != null ? this : null;
		inputType = new InputType(context, field);
		textField = new TextField(context, settings, field);
		textSelection = new TextSelection(context, inputType);

		// changing the TextField and notifying all interested classes is an atomic operation
		appHacks.setDependencies(inputType, textField, textSelection);
		suggestionOps.setDependencies(appHacks, inputType, textField, statusBar);
	}


	protected void validateLanguages() {
		mEnabledLanguages = InputModeValidator.validateEnabledLanguages(mEnabledLanguages);
		mLanguage = InputModeValidator.validateLanguage(mLanguage, mEnabledLanguages);
		settings.saveInputLanguage(mLanguage.getId());
		settings.saveEnabledLanguageIds(mEnabledLanguages);
	}


	protected void onFinishTyping(boolean willExitInput) {
		finishQwertyComposing(); // BestT9keyboard
		if (willExitInput) {
			qwertySymbols = 0;
		}
		if (shiftStateDebounceHandler != null) {
			shiftStateDebounceHandler.removeCallbacksAndMessages(null);
			shiftStateDebounceHandler = null;
		}

		if (willExitInput) {
			mInputMode = InputMode.getInstance(null, null, null, null, InputMode.MODE_PASSTHROUGH);
			setInputField(null);
		} else {
			mInputMode.reset();
		}
	}


	// ---------------- BestT9keyboard: QWERTY input ----------------
	@NonNull protected final io.github.sspanak.tt9.ime.helpers.HangulComposer hangul = new io.github.sspanak.tt9.ime.helpers.HangulComposer();
	protected int qwertyShift = 0; // 0 = off, 1 = next letter only, 2 = locked
	@NonNull private String hangulShown = ""; // the syllable being composed, already typed in the field

	public int getQwertyShift() { return qwertyShift; }

	public void nextQwertyShift() {
		qwertyShift = (qwertyShift + 1) % 3;
		mainView.renderDynamicKeys();
	}

	protected int qwertySymbols = 0; // 0 = letters, 1 or 2 = symbols page

	public boolean isQwertyActive() {
		return settings.isMainLayoutNumpad() && settings.isQwertyLanguage(mLanguage) && !InputModeKind.isPassthrough(mInputMode);
	}

	/** 0 = letters, 1 or 2 = symbols page. Numeric fields and the 123 mode always show symbols. */
	public int getQwertySymbolsPage() {
		if (qwertySymbols > 0) {
			return qwertySymbols;
		}
		return InputModeKind.isNumeric(mInputMode) ? 1 : 0;
	}

	public void toggleQwertySymbols() {
		finishQwertyComposing();
		if (getQwertySymbolsPage() > 0) {
			qwertySymbols = 0;
			if (InputModeKind.isNumeric(mInputMode)) {
				new io.github.sspanak.tt9.commands.CmdNextInputMode().run((TraditionalT9) this);
			}
		} else {
			qwertySymbols = 1;
		}
		mainView.render();
	}

	public void nextQwertySymbolsPage() {
		qwertySymbols = getQwertySymbolsPage() == 1 ? 2 : 1;
		mainView.renderDynamicKeys();
	}

	/** How many rows the QWERTY panel has without the bottom row. */
	public int getQwertyRowCount() {
		return getQwertySymbolsPage() > 0 || settings.getQwertyNumberRow() ? 4 : 3;
	}

	/** Types one letter from the QWERTY layout. Korean jamo are combined into syllables. */
	public boolean onQwertyLetter(@NonNull String letter) {
		if (InputModeKind.isPassthrough(mInputMode)) {
			return false;
		}

		suggestionOps.cancelDelayedAccept();
		if (qwertySuggestionsShown) {
			clearQwertySuggestions(); // only a hint, the typed text stays as it is
		} else if (!suggestionOps.isEmpty()) {
			final String pending = suggestionOps.acceptIncomplete();
			if (!pending.isEmpty()) {
				mInputMode.onAcceptSuggestion(pending);
			}
		}
		textField.finishComposingText();

		if (LanguageKind.isKorean(mLanguage) && io.github.sspanak.tt9.ime.helpers.HangulComposer.isJamo(letter)) {
			// The syllable being composed is typed as normal text and replaced on every new jamo.
			// Composing text is not used, because many apps handle it in their own way.
			if (!hangul.isEmpty() && !textField.getStringBeforeCursor(hangulShown.length()).equals(hangulShown)) {
				hangul.reset(); // the cursor has moved, start a new syllable
				hangulShown = "";
			}
			if (!hangulShown.isEmpty()) {
				textField.deleteChars(mLanguage, hangulShown.length());
			}
			final String done = hangul.input(letter);
			hangulShown = hangul.getComposing();
			textField.setText(done + hangulShown);
		} else {
			finishQwertyComposing();
			textField.setText(letter);
		}

		if (qwertyShift == 1) {
			qwertyShift = 0;
			mainView.renderDynamicKeys();
		}

		forceShowWindow();
		updateQwertySuggestions();
		return true;
	}

	/** Removes the last jamo of the syllable being composed. Returns false when there is nothing composed. */
	public boolean onQwertyBackspace() {
		if (hangul.isEmpty()) {
			return false;
		}

		if (!textField.getStringBeforeCursor(hangulShown.length()).equals(hangulShown)) {
			hangul.reset(); // the cursor has moved, delete normally
			hangulShown = "";
			return false;
		}

		textField.deleteChars(mLanguage, hangulShown.length());
		hangul.backspace();
		hangulShown = hangul.getComposing();
		if (!hangulShown.isEmpty()) {
			textField.setText(hangulShown);
		}
		return true;
	}

	/**
	 * Commits everything that is still pending (a T9 word, a space waiting for a special character,
	 * a Korean syllable), so that nothing is re-interpreted in the next language.
	 */
	public void acceptPendingInput() {
		suggestionOps.cancelDelayedAccept();
		clearQwertySuggestions();
		if (!suggestionOps.isEmpty()) {
			final String word = suggestionOps.acceptIncomplete();
			if (!word.isEmpty()) {
				mInputMode.onAcceptSuggestion(word);
			}
		}
		mInputMode.reset();
		textField.finishComposingText();
		finishQwertyComposing();
	}

	/** Commits the Korean syllable being composed, if any. */
	public void finishQwertyComposing() {
		hangul.reset(); // the syllable is already in the field, just stop composing it
		hangulShown = "";
	}
	// QWERTY word suggestions. They are only hints: the typed text is never replaced, unless a
	// suggestion is tapped. Space keeps what was typed.
	private boolean qwertySuggestionsShown = false;
	private long qwertySuggestionsRequest = 0;
	private static final int QWERTY_SUGGESTIONS_MAX = 12;
	private static final int QWERTY_COMPLETE_FROM_LETTERS = 2;
	private final android.os.Handler qwertyHandler = new android.os.Handler(android.os.Looper.getMainLooper());

	private boolean isQwertySuggestionsAllowed() {
		return
			isQwertyActive()
			&& settings.getQwertySuggestions()
			&& getQwertySymbolsPage() == 0
			&& inputType != null && inputType.isText() && !inputType.isPassword() && !inputType.isEmail()
			&& !InputModeKind.isNumeric(mInputMode);
	}

	/** The letters of the word right before the cursor ("" when the cursor is after a space). */
	@NonNull private String getQwertyWordBeforeCursor() {
		final String before = textField.getStringBeforeCursor(48);
		int start = before.length();
		while (start > 0 && Character.isLetter(before.charAt(start - 1))) {
			start--;
		}
		return before.substring(start);
	}

	protected void clearQwertySuggestions() {
		qwertySuggestionsRequest++;
		if (qwertySuggestionsShown) {
			qwertySuggestionsShown = false;
			suggestionOps.set(null);
		}
	}

	private void showQwertySuggestions(long request, @Nullable ArrayList<String> words) {
		if (request != qwertySuggestionsRequest || !isQwertySuggestionsAllowed()) {
			return;
		}
		if (words == null || words.isEmpty()) {
			clearQwertySuggestions();
			return;
		}
		qwertySuggestionsShown = true;
		suggestionOps.set(words, -1, false);
	}

	/** Loads the suggestions for the word being typed, or the next word after a space. */
	protected void updateQwertySuggestions() {
		final long request = ++qwertySuggestionsRequest;
		if (!isQwertySuggestionsAllowed()) {
			clearQwertySuggestions();
			return;
		}

		final String word = getQwertyWordBeforeCursor();
		final Language language = mLanguage;

		if (word.length() >= QWERTY_COMPLETE_FROM_LETTERS && !LanguageKind.isKorean(language)) {
			DataStore.getCompletions(
				(words) -> qwertyHandler.post(() -> showQwertySuggestions(request, adjustQwertyCase(words, word, language))),
				language, word, QWERTY_SUGGESTIONS_MAX
			);
			return;
		}

		final String before = textField.getStringBeforeCursor(48);
		if (word.isEmpty() && !before.trim().isEmpty() && TextTools.endsWithSpace(before)) {
			final String[] surroundingText = textField.getSurroundingStringForAutoAssistance(settings, mInputMode);
			mindReader
				.setTextCase(mInputMode.getTextCaseRaw())
				.setLanguage(language)
				.guess(mInputMode, surroundingText, null, () -> qwertyHandler.post(() -> {
					ArrayList<String> guesses = mindReader.getGuesses();
					if (guesses.size() > QWERTY_SUGGESTIONS_MAX) {
						guesses = new ArrayList<>(guesses.subList(0, QWERTY_SUGGESTIONS_MAX));
					}
					showQwertySuggestions(request, guesses);
				}), true);
			return;
		}

		clearQwertySuggestions();
	}

	/** "При" gives "Привет", "ПРИ" gives "ПРИВЕТ", "при" keeps the dictionary case ("Москва"). */
	@NonNull private static ArrayList<String> adjustQwertyCase(@Nullable ArrayList<String> words, @NonNull String typed, @NonNull Language language) {
		ArrayList<String> result = new ArrayList<>();
		if (words == null || typed.isEmpty()) {
			return result;
		}
		final boolean allCaps = typed.length() > 1 && typed.equals(typed.toUpperCase(language.getLocale()));
		final boolean capitalized = Character.isUpperCase(typed.charAt(0));
		for (String w : words) {
			String adjusted = w;
			if (allCaps) {
				adjusted = w.toUpperCase(language.getLocale());
			} else if (capitalized && !w.isEmpty()) {
				adjusted = w.substring(0, 1).toUpperCase(language.getLocale()) + w.substring(1);
			}
			if (!result.contains(adjusted)) {
				result.add(adjusted);
			}
		}
		return result;
	}

	/**
	 * Replaces the word being typed with the tapped suggestion and adds a space. Returns false when
	 * the suggestion bar does not show QWERTY suggestions.
	 */
	protected boolean acceptQwertySuggestion() {
		if (!qwertySuggestionsShown) {
			return false;
		}

		final String chosen = suggestionOps.getCurrent();
		final String typed = getQwertyWordBeforeCursor();
		clearQwertySuggestions();
		if (chosen == null || chosen.isEmpty()) {
			return true;
		}

		finishQwertyComposing();
		if (!typed.isEmpty()) {
			textField.deleteChars(mLanguage, typed.length());
		}
		final String space = Characters.getSpace(mLanguage);
		final boolean spaceAfter = textField.getStringAfterCursor(1).startsWith(space);
		textField.setText(spaceAfter ? chosen : chosen + space);

		// the chosen word comes up earlier next time
		if (!typed.isEmpty() && settings.getPredictTopWords()) {
			try {
				final String dictionaryWord = chosen.toLowerCase(mLanguage.getLocale());
				DataStore.makeTopWord(mLanguage, dictionaryWord, mLanguage.getDigitSequenceForWord(dictionaryWord));
			} catch (Exception ignored) {}
		}

		forceShowWindow();
		updateQwertySuggestions(); // the next word
		return true;
	}
	// ---------------- /BestT9keyboard ----------------


	@Override
	public boolean onBackspace(int repeat) {
		// Dialer fields seem to handle backspace on their own, and we must ignore it,
		// otherwise, a keyDown race condition occurs for all keys.
		if (InputModeKind.isPassthrough(mInputMode)) {
			return false;
		}

		if (isQwertyActive()) { // BestT9keyboard: refresh the suggestions after deleting
			clearQwertySuggestions();
			qwertyHandler.post(this::updateQwertySuggestions);
		}

		if (onQwertyBackspace()) { // BestT9keyboard: Korean syllable being composed
			return true;
		}

		mindReader.clearContext();

		if (appHacks.onBackspace(settings, mInputMode)) {
			mInputMode.reset();
			mainView.renderDynamicKeys();
			return false;
		}

		suggestionOps.cancelDelayedAccept();
		resetKeyRepeat();

		if (settings.getBackspaceAcceleration() && repeat > 0 && repeat % SettingsStore.BACKSPACE_ACCELERATION_REPEAT_DEBOUNCE != 0) {
			return true;
		}

		mInputMode.beforeDeleteText();

		// load new words only if there is no selected text, because it would be confusing
		if (repeat == 0 && mInputMode.onBackspace() && textSelection.isEmpty()) {
			final Runnable onLoad = InputModeKind.isRecomposing(mInputMode) ? null : () -> recompose(repeat, false);
			getSuggestions(0, null, onLoad);
		} else {
			suggestionOps.commitCurrent(false, true);
			mInputMode.reset();
			deleteText(settings.getBackspaceAcceleration() && repeat > 0);
			updateShiftStateDebounced(null, mInputMode.noSuggestions(), false); // backspace may change the text too much, so no beforeCursor cache for now
			recompose(repeat, !textSelection.isEmpty());
		}

		return true;
	}


	/**
	 * onNumber
	 *
	 * @param key     Must be a number from 1 to 9, not a "KeyEvent.KEYCODE_X"
	 * @param hold    If "true" we are calling the handler, because the key is being held.
	 * @param repeat  If "true" we are calling the handler, because the key was pressed more than once
	 * @return boolean
	 */
	protected boolean onNumber(int key, boolean hold, int repeat) {
		suggestionOps.cancelDelayedAccept();

		// BestT9keyboard: next-word guesses are only hints, typing ignores them
		if (suggestionOps.containsOnlyGuesses()) {
			suggestionOps.set(null);
		}

		hold = hold && settings.getHoldToType();
		String[] surroundingChars = textField.getSurroundingStringForAutoAssistance(settings, mInputMode);
		String lastWord = null;

		// Automatically accept the previous word, when the next one is a space or punctuation,
		// instead of requiring "OK" before that.
		// First pass, analyze the incoming key press and decide whether it could be the start of
		// a new word. In case we do accept it, we preserve the suggestion list instead of clearing,
		// to prevent flashing while the next suggestions are being loaded.

		if (mInputMode.shouldAcceptPreviousSuggestion(suggestionOps.getCurrent(), key, hold) || shouldAcceptGuessesOnNumber(key)) {
			// WARNING! Ensure the code after "acceptIncompleteAndKeepList()" does not depend on
			// the suggestions in SuggestionOps, since we don't clear that list.
			lastWord = suggestionOps.acceptIncompleteAndKeepList();
			mInputMode.onAcceptSuggestion(lastWord);
			surroundingChars = autoCorrectSpace(lastWord, surroundingChars, false, key);
			mindReader.setContext(mInputMode, mLanguage, surroundingChars, lastWord);
		}

		// Auto-adjust the text case before each word/char, if the InputMode supports it.
		mInputMode.determineNextWordTextCase(surroundingChars[0], key);

		if (!mInputMode.onNumber(key, hold, repeat, surroundingChars)) {
			forceShowWindow();
			return false;
		}

		if (mInputMode.shouldSelectNextSuggestion() && !mInputMode.noSuggestions()) {
			final Command scroll = LanguageKind.isRTL(mLanguage) ? cmdPreviousSuggestion : cmdNextSuggestion;
			scroll.run(getFinalContext());
			suggestionOps.scheduleDelayedAccept(mInputMode.getAutoAcceptTimeout());
		} else {
			final double loadingId = Math.random();
			autoCompleteOnNumber(loadingId, surroundingChars, lastWord, key);
			getSuggestions(loadingId, null, null);
		}

		return true;
	}


	public boolean onText(String text, boolean validateOnly) {
		if (mInputMode.shouldIgnoreText(text)) {
			return false;
		}

		if (validateOnly) {
			return true;
		}

		finishQwertyComposing(); // BestT9keyboard
		clearQwertySuggestions(); // BestT9keyboard: space and punctuation keep the typed word

		suggestionOps.cancelDelayedAccept();

		String[] surroundingChars;

		// accept the previously typed word (if any)
		String lastWord = suggestionOps.acceptIncomplete();
		if (lastWord.isEmpty()) {
			surroundingChars = textField.getSurroundingStringForAutoAssistance(settings, mInputMode);
		} else {
			mInputMode.onAcceptSuggestion(lastWord);
			surroundingChars = autoCorrectSpace(
				lastWord,
				textField.getSurroundingStringForAutoAssistance(settings, mInputMode),
				false,
				-1
			);
		}

		mindReader.setContext(mInputMode, mLanguage, surroundingChars, text);

		// "type" and accept the new word
		mInputMode.onAcceptSuggestion(text);
		textField.setText(text);
		surroundingChars[0] += text;
		surroundingChars = autoCorrectSpace(text, surroundingChars, true, -1);

		if (surroundingChars[0].endsWith(Characters.getSpace(mLanguage))) {
			waitForSpaceTrimKey();
		}

		forceShowWindow();

		mInputMode.determineNextWordTextCase(surroundingChars[0], -1);
		updateShiftState(surroundingChars[0], false, false);

		updateQwertySuggestions(); // BestT9keyboard: the next word after a space

		return true;
	}


	@NonNull
	protected String[] autoCorrectSpace(@Nullable String currentWord, @NonNull String[] surroundingChars, boolean isWordAcceptedManually, int nextKey) {
		if (currentWord == null || currentWord.isEmpty() || !settings.isAutoAssistanceOn(mInputMode)) {
			return surroundingChars;
		}

		String previousChars = surroundingChars[0];
		final String nextChars = surroundingChars[1];

		if (!inputType.isRustDesk() && mInputMode.shouldDeletePrecedingSpace(previousChars)) {
			textField.deletePrecedingSpace(currentWord);
			if (previousChars.endsWith(" " + currentWord) && previousChars.length() > currentWord.length()) {
				final int precedingSpace = previousChars.length() - currentWord.length() - 1;
				previousChars = previousChars.substring(0, precedingSpace) + currentWord;
			}
		}

		if (mInputMode.shouldAddPrecedingSpace(previousChars)) {
			textField.addPrecedingSpace(currentWord);
			if (previousChars.endsWith(currentWord)) {
				final int startOfWord = previousChars.length() - currentWord.length();
				previousChars = previousChars.substring(0, startOfWord) + " " + currentWord;
			}
		}

		if (mInputMode.shouldAddTrailingSpace(previousChars, nextChars, isWordAcceptedManually, nextKey)) {
			textField.setText(" ");
			previousChars += " ";
		}

		return new String[] { previousChars, nextChars };
	}


	private void deleteText(boolean deleteMany) {
		int charsToDelete = 1;

		if (!textSelection.isEmpty()) {
			charsToDelete = textSelection.length();
			textSelection.clear(false);
		} else if (deleteMany) {
			charsToDelete = textField.getComposingText().length();
			charsToDelete = charsToDelete > 0 ? charsToDelete : Math.max(textField.getPaddedWordBeforeCursorLength(), 1);
		}

		textField.deleteChars(mLanguage, charsToDelete);
	}


	/**
	 * determineLanguage
	 * Restore the last language or auto-select a more appropriate one, if the application hints so.
	 * In case the settings are not valid, we will fall back to the default language.
	 */
	private boolean determineLanguage() {
		mEnabledLanguages = settings.getEnabledLanguageIds();

		int oldLang = mLanguage != null ? mLanguage.getId() : -1;
		mLanguage = LanguageCollection.getLanguage(settings.getInputLanguage());
		validateLanguages();

		Language appLanguage = textField.getLanguage(mEnabledLanguages);
		if (appLanguage != null) {
			mLanguage = appLanguage;
		}

		return oldLang != mLanguage.getId();
	}


	/**
	 * determineTextCase
	 * Restore the last used text case or auto-select a new one based on the input field properties.
	 */
	protected void determineTextCase() {
		InputModeValidator.validateTextCase(mInputMode, settings.getTextCase());
	}


	/**
	 * determineInputModeId
	 * Return the last input mode ID or choose a more appropriate one.
	 * Some input fields support only numbers or are not suited for predictions (e.g. password fields).
	 * Others do not support text retrieval or composing text, or the AppHacks detected them as incompatible with us.
	 * We do not want to handle any of these, hence we pass through all input to the system.
	 */
	protected int determineInputModeId() {
		if (!inputType.isValid() || (inputType.isLimited() && !inputType.isTeamsInitial() && !inputType.isTermux())) {
			return InputMode.MODE_PASSTHROUGH;
		}

		allowedInputModes = new ArrayList<>(inputType.determineInputModes(getApplicationContext()));
		if (LanguageKind.isJapanese(mLanguage)) {
			determineJapaneseInputModes();
		}

		if (!mLanguage.hasABC()) {
			allowedInputModes.remove((Integer) InputMode.MODE_ABC);
		}

		if (!settings.getPredictiveMode()) {
			allowedInputModes.remove((Integer) InputMode.MODE_PREDICTIVE);
		}

		return InputModeValidator.validateMode(settings.getInputMode(), allowedInputModes);
	}


	/**
	 * In Japanese, Hiragana and Katakana modes are the equivalents of ABC mode in other languages.
	 * So when typing letters is possible (ABC mode allowed), we replace ABC with these two modes.
	 */
	private void determineJapaneseInputModes() {
		if (allowedInputModes.contains(InputMode.MODE_ABC)) {
			allowedInputModes.add(InputMode.MODE_HIRAGANA);
			allowedInputModes.add(InputMode.MODE_KATAKANA);
		}
	}


	/**
	 * determineInputMode
	 * Same as determineInputModeId(), but returns an actual InputMode.
	 */
	protected InputMode determineInputMode() {
		return InputMode.getInstance(settings, mLanguage, inputType, textField, determineInputModeId());
	}


	/**
	 * BestT9keyboard: continue the word before the cursor in T9, e.g. "прил" + more keys -> "прилагать".
	 * The letters already typed become the start of the T9 key sequence.
	 */
	protected void continueWordInT9() {
		if (!InputModeKind.isPredictive(mInputMode) || DictionaryLoader.isRunning()) {
			return;
		}
		final String previousWord = mInputMode.recompose();
		if (textField.recompose(previousWord)) {
			getSuggestions(0, previousWord, null);
		} else {
			mInputMode.reset();
		}
	}


	/**
	 * Try to recompose the current word after a backspace operation. If successful, load new
	 * suggestions. Otherwise, reset the InputMode.
	 */
	private void recompose(int backspaceRepeat, boolean isTextSelected) {
		if (!settings.getBackspaceRecomposing() || backspaceRepeat > 0 || isFnPanelVisible() || isTextSelected || !suggestionOps.isEmpty() || DictionaryLoader.isRunning()) {
			return;
		}

		final String previousWord = mInputMode.recompose();
		if (textField.recompose(previousWord)) {
			getSuggestions(0, previousWord, null);
		} else {
			mInputMode.reset();
		}
	}


	@Override
	public void onUpdateSelection(int oldSelStart, int oldSelEnd, int newSelStart, int newSelEnd, int candidatesStart, int candidatesEnd) {
//		Logger.d("onUpdateSelection", "old (" + oldSelStart + ", " + oldSelEnd + ") => new (" + newSelStart + ", " + newSelEnd + "); candidates = (" + candidatesStart + ", " + candidatesEnd + ")");

		super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd);
		textSelection.onSelectionUpdate(newSelStart, newSelEnd);

		// in case the app has modified the InputField and moved the cursor without notifying us...
		if (CursorOps.isInputReset(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)) {
			stopWaitingForSpaceTrimKey();
			mindReader.clearContext();
			if (!appHacks.acceptComposingTextOnCursorReset(mInputMode, suggestionOps, textField)) {
				suggestionOps.clear();
			}
			return;
		}

		// If the cursor moves while composing a word (usually, because the user has touched the screen outside the word), we must
		// end typing end accept the word. Otherwise, the cursor would jump back at the end of the word, after the next key press.
		// This is confusing from user perspective, so we want to avoid it.
		if (CursorOps.isMovedWhileTyping(newSelStart, newSelEnd, candidatesStart, candidatesEnd)) {
			stopWaitingForSpaceTrimKey();
			mInputMode.onCursorMove(suggestionOps.acceptIncomplete());
			mindReader.clearContext();
			return;
		}

		// Prevent deleting a space using the left arrow key, if the user has moved the cursor to another
		// location. This prevents undesired deletion of the space, in the middle of the text.
		if (CursorOps.isMovedFar(newSelStart, newSelEnd, oldSelStart, oldSelEnd)) {
			stopWaitingForSpaceTrimKey();
		}
	}


	protected void updateShiftStateDebounced(@Nullable String beforeCursor, boolean determineTextCase, boolean onlyWhenLetters) {
		if (shiftStateDebounceHandler == null) {
			shiftStateDebounceHandler = new Handler(Looper.getMainLooper());
		} else {
			shiftStateDebounceHandler.removeCallbacksAndMessages(null);
		}
		shiftStateDebounceHandler.postDelayed(() -> updateShiftState(beforeCursor, determineTextCase, onlyWhenLetters), SettingsStore.SHIFT_STATE_DEBOUNCE_TIME);
	}


	protected void updateShiftState(@Nullable String beforeCursor, boolean determineTextCase, boolean onlyWhenLetters) {
		if (onlyWhenLetters && !new Text(suggestionOps.getCurrent()).isAlphabetic()) {
			return;
		}

		if (determineTextCase) {
			beforeCursor = beforeCursor != null ? beforeCursor : textField.getStringBeforeCursor();
			mInputMode.determineNextWordTextCase(beforeCursor, -1);
		}

		getDisplayTextCase(mLanguage, mInputMode.getTextCase());
		setStatusIcon(mInputMode, mLanguage);
		mainView.renderDynamicKeys();
		if (!mainView.isTextEditingPaletteShown() && !mainView.isCommandPaletteShown()) {
			statusBar.setText(mInputMode);
		}
	}
}
