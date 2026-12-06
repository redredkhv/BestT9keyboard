package io.github.sspanak.tt9.ui.dialogs;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import io.github.sspanak.tt9.R;
import io.github.sspanak.tt9.db.DataStore;
import io.github.sspanak.tt9.ime.TraditionalT9;
import io.github.sspanak.tt9.languages.Language;
import io.github.sspanak.tt9.preferences.settings.SettingsStore;
import io.github.sspanak.tt9.ui.UI;

public class AddWordDialog extends PopupDialog {
	@NonNull private final Language language;
	@NonNull private final SettingsStore settings;
	@Nullable private final String word;
	@NonNull private final TraditionalT9 tt9;


	public AddWordDialog(@NonNull TraditionalT9 tt9, @NonNull Language language, @Nullable String word) {
		super(tt9, R.style.TTheme_AddWord);

		title = tt9.getResources().getString(R.string.add_word_title);
		OKLabel = tt9.getResources().getString(R.string.add_word_add);
		message = tt9.getString(R.string.add_word_confirm, word, language.getName());
		settings = tt9.getSettings();

		this.language = language;
		this.word = word;
		this.tt9 = tt9;
	}

	private void onOK() {
		close();
		DataStore.put(
			(result) -> {
				String message = result.toHumanFriendlyString(context);
				// BestT9keyboard: a word that is already in the dictionary is moved up, which is what "+" is
				// usually meant for, and the result is shown on the keyboard, where it is easy to see
				if (result.statusCode() == io.github.sspanak.tt9.db.entities.AddWordResult.CODE_WORD_EXISTS && word != null) {
					try {
						DataStore.makeTopWord(language, word, language.getDigitSequenceForWord(word));
						message = context.getString(R.string.bt9_add_word_exists_moved_up, word);
					} catch (Exception ignored) {}
				}
				final String text = message;
				new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
					tt9.showTemporaryStatus(text);
					UI.toastLong(context, text);
				});
			},
			language,
			word,
			settings.getPredictTopWords()
		);
	}


	public void show() {
		if (word == null || word.isEmpty()) {
			UI.toastLong(context, R.string.add_word_no_selection);
			close();
			return;
		}

		if (settings.getAddWordsNoConfirmation()) {
			onOK();
			return;
		}

		if (!render(this::onOK, null, null)) {
			onOK();
		}
	}
}
