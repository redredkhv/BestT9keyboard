package io.github.sspanak.tt9.preferences.settings;

import android.content.Context;
import android.util.TypedValue;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.HashMap;

import io.github.sspanak.tt9.R;
import io.github.sspanak.tt9.preferences.screens.appearance.DropDownKeyHeight;
import io.github.sspanak.tt9.preferences.screens.appearance.DropDownNumpadFnKeyScale;
import io.github.sspanak.tt9.preferences.screens.appearance.DropDownNumpadKeyFontSize;
import io.github.sspanak.tt9.preferences.screens.appearance.DropDownNumpadShape;
import io.github.sspanak.tt9.preferences.screens.appearance.SwitchLeftRightArrows;
import io.github.sspanak.tt9.preferences.screens.appearance.SwitchShowArrowsUpDown;
import io.github.sspanak.tt9.preferences.screens.appearanceUnfolded.DropDownKeyHeightUnfolded;
import io.github.sspanak.tt9.preferences.screens.appearanceUnfolded.DropDownNumpadFnKeyScaleUnfolded;
import io.github.sspanak.tt9.preferences.screens.appearanceUnfolded.DropDownNumpadKeyFontSizeUnfolded;
import io.github.sspanak.tt9.preferences.screens.fnKeyOrder.FnKeyOrderValidator;
import io.github.sspanak.tt9.preferences.screens.keypad.SwitchAllowSystemTapSound;
import io.github.sspanak.tt9.util.sys.DeviceInfo;

public class SettingsVirtualNumpad extends SettingsCustomKeyActions {
	public final static int NUMPAD_SHAPE_SQUARE = 0;
	public final static int NUMPAD_SHAPE_V = 1;
	public final static int NUMPAD_SHAPE_LONG_SPACE = 2;

	public static final String DEFAULT_LFN_KEY_ORDER = "4"; // BestT9keyboard: punctuation block above, "12#" (input mode) below
	public static final String DEFAULT_RFN_KEY_ORDER = "5238"; // BestT9keyboard: backspace, add word, shift, OK

	public static final HashMap<Character, Integer> KEY_ORDER_MAP = new HashMap<>() {{
		put('1', R.id.soft_key_wrapper_1);
		put('2', R.id.soft_key_wrapper_2);
		put('3', R.id.soft_key_wrapper_3);
		put('4', R.id.soft_key_wrapper_4);
		put('5', R.id.soft_key_wrapper_5);
		put('6', R.id.soft_key_wrapper_6);
		put('7', R.id.soft_key_wrapper_7);
		put('8', R.id.soft_key_wrapper_8);
		put('C', R.id.soft_key_wrapper_c);
		put('E', R.id.soft_key_wrapper_e);
		put('L', R.id.soft_key_wrapper_l);
		put('N', R.id.soft_key_wrapper_n);
		put('R', R.id.soft_key_wrapper_r);
		put('T', R.id.soft_key_wrapper_t);
		put('V', R.id.soft_key_wrapper_v);
	}};

	SettingsVirtualNumpad(Context context) {
		super(context);
	}

	public boolean getAllowSystemTapSound() {
		return prefs.getBoolean(SwitchAllowSystemTapSound.NAME, SwitchAllowSystemTapSound.DEFAULT);
	}

	public boolean getArrowsLeftRight() {
		return prefs.getBoolean(SwitchLeftRightArrows.NAME, SwitchLeftRightArrows.DEFAULT);
	}

	public boolean getArrowsUpDown() {
		return prefs.getBoolean(SwitchShowArrowsUpDown.NAME, SwitchShowArrowsUpDown.DEFAULT);
	}

	public boolean getHardwareKeyVisualFeedback() {
		return prefs.getBoolean("pref_hardware_key_visual_feedback", false);
	}

	public boolean isFnKeyOrderEnabled() {
		return isMainLayoutNumpad() && !DeviceInfo.noTouchScreen(context);
	}

	// BestT9keyboard: languages typed on a QWERTY layout instead of T9
	public static final String PREF_QWERTY_LANGUAGES = "pref_bt9_qwerty_languages";
	public static final java.util.Set<String> DEFAULT_QWERTY_LANGUAGES = new java.util.HashSet<>(java.util.Arrays.asList("en", "ko"));

	@NonNull public java.util.Set<String> getQwertyLanguages() {
		java.util.Set<String> value = prefs.getStringSet(PREF_QWERTY_LANGUAGES, DEFAULT_QWERTY_LANGUAGES);
		return value != null ? value : DEFAULT_QWERTY_LANGUAGES;
	}

	public void setQwertyLanguage(@NonNull String languageCode, boolean qwerty) {
		java.util.Set<String> value = new java.util.HashSet<>(getQwertyLanguages());
		if (qwerty) {
			value.add(languageCode);
		} else {
			value.remove(languageCode);
		}
		getPrefsEditor().putStringSet(PREF_QWERTY_LANGUAGES, value).apply();
	}

	// BestT9keyboard: the enabled languages at the time of the last automatic dictionary sync
	@NonNull public String getLastSyncedLanguages() {
		String value = prefs.getString("pref_bt9_last_synced_languages", "");
		return value != null ? value : "";
	}

	public void setLastSyncedLanguages(@NonNull String value) {
		getPrefsEditor().putString("pref_bt9_last_synced_languages", value).apply();
	}

	// BestT9keyboard: the built-in hyphenated words have been added for this language
	public boolean isHyphenatedWordsSeeded(@NonNull String languageCode) {
		return prefs.getBoolean("pref_bt9_hyphenated_seeded_v2_" + languageCode, false);
	}

	public void setHyphenatedWordsSeeded(@NonNull String languageCode) {
		getPrefsEditor().putBoolean("pref_bt9_hyphenated_seeded_v2_" + languageCode, true).apply();
	}

	// BestT9keyboard: one-time removal of repeated custom words left by earlier builds
	public boolean isCustomWordsDeduplicated() {
		return prefs.getBoolean("pref_bt9_custom_words_deduplicated_v1", false);
	}

	public void setCustomWordsDeduplicated() {
		getPrefsEditor().putBoolean("pref_bt9_custom_words_deduplicated_v1", true).apply();
	}

	// BestT9keyboard: a row of digits above the QWERTY letters
	public static final String PREF_QWERTY_NUMBER_ROW = "pref_bt9_qwerty_number_row";

	// BestT9keyboard: word suggestions while typing on QWERTY and the next word after a space
	public static final String PREF_QWERTY_SUGGESTIONS = "pref_bt9_qwerty_suggestions";

	public boolean getQwertySuggestions() {
		return prefs.getBoolean(PREF_QWERTY_SUGGESTIONS, true);
	}

	public boolean getQwertyNumberRow() {
		return prefs.getBoolean(PREF_QWERTY_NUMBER_ROW, false);
	}

	// BestT9keyboard: how to switch the language: "swipe" = swipe on the spacebar (and hold the mode key), "key" = hold the mode key only
	public static final String PREF_LANG_SWITCH = "pref_bt9_lang_switch";

	public boolean isLanguageSwitchBySwipe() {
		return !"key".equals(prefs.getString(PREF_LANG_SWITCH, "swipe"));
	}

	public boolean isQwertyLanguage(@androidx.annotation.Nullable io.github.sspanak.tt9.languages.Language language) {
		final String code = io.github.sspanak.tt9.ui.main.keys.QwertyLayouts.getCode(language);
		return io.github.sspanak.tt9.ui.main.keys.QwertyLayouts.has(code) && getQwertyLanguages().contains(code);
	}

	// BestT9keyboard: the four TouchPal-style punctuation keys in the left column
	public static final String[] PUNCT_KEY_DEFAULTS = {"!", "?", ",", "~"};

	@NonNull public String getPunctKeyChar(int index) {
		if (index < 0 || index >= PUNCT_KEY_DEFAULTS.length) {
			return "";
		}
		final String value = prefs.getString("pref_bt9_punct_" + (index + 1), PUNCT_KEY_DEFAULTS[index]);
		return value == null || value.trim().isEmpty() ? PUNCT_KEY_DEFAULTS[index] : value.trim();
	}

	@NonNull public String getLfnKeyOrder() {
		return prefs.getString("pref_lfn_key_order", DEFAULT_LFN_KEY_ORDER);
	}

	@NonNull public String getRfnKeyOrder() {
		return prefs.getString("pref_rfn_key_order", DEFAULT_RFN_KEY_ORDER);
	}

	public FnKeyOrderValidator setFnKeyOrder(String left, String right) {
		FnKeyOrderValidator validator = new FnKeyOrderValidator(left, right);
		if (validator.validate()) {
			getPrefsEditor()
				.putString("pref_rfn_key_order", right.toUpperCase())
				.putString("pref_lfn_key_order", left.toUpperCase())
				.apply();
		}

		return validator;
	}

	public int getNumpadKeyDefaultHeight() {
		return context.getResources().getDimensionPixelSize(R.dimen.numpad_key_height);
	}

	public int getNumpadKeyHeight(@Nullable Boolean folded) {
		return getStringifiedInt(
			getFoldedAuto(folded) ? DropDownKeyHeight.NAME : DropDownKeyHeightUnfolded.NAME,
			getNumpadKeyDefaultHeight()
		);
	}

	public float getNumpadFnKeyDefaultScale() {
		// The simpler getResource.getFloat() requires API 29, so we must get the value manually.
		try {
			TypedValue outValue = new TypedValue();
			context.getResources().getValue(R.dimen.numpad_key_fn_layout_weight, outValue, true);
			return outValue.getFloat();
		} catch (Exception e) {
			return 0.625f;
		}
	}

	public float getNumpadFnKeyScale(@Nullable Boolean folded) {
		return getStringifiedFloat(
			getFoldedAuto(folded) ? DropDownNumpadFnKeyScale.NAME : DropDownNumpadFnKeyScaleUnfolded.NAME,
			getNumpadFnKeyDefaultScale()
		);
	}

	public int getNumpadKeyFontSizePercent(@Nullable Boolean folded) {
		final String key = getFoldedAuto(folded) ? DropDownNumpadKeyFontSize.NAME : DropDownNumpadKeyFontSizeUnfolded.NAME;
		return isMainLayoutLarge() ? getStringifiedInt(key, 100) : 100;
	}

	public int getNumpadShape() {
		return getStringifiedInt(DropDownNumpadShape.NAME, NUMPAD_SHAPE_LONG_SPACE); // BestT9keyboard: long spacebar by default
	}

	public boolean isNumpadShapeLongSpace() { return getNumpadShape() == NUMPAD_SHAPE_LONG_SPACE; }
	public boolean isNumpadShapeV() { return getNumpadShape() == NUMPAD_SHAPE_V; }


	public boolean getTutorialSeen() {
		if (isMainLayoutClassic()) {
			return prefs.getBoolean("pref_tutorial_classic_seen", false);
		} else if (isMainLayoutNumpad()) {
			return prefs.getBoolean("pref_tutorial_fn_keys_seen", false);
		} else {
			return false;
		}
	}


	public void setTutorialSeen() {
		if (isMainLayoutClassic()) {
			getPrefsEditor().putBoolean("pref_tutorial_classic_seen", true).apply();
		} else if (isMainLayoutNumpad()) {
			getPrefsEditor().putBoolean("pref_tutorial_fn_keys_seen", true).apply();
		}
	}
}
