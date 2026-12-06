package io.github.sspanak.tt9.db.sqlite;

import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteStatement;

import androidx.annotation.NonNull;

public class DeleteOps {
	public static void delete(@NonNull SQLiteDatabase db, int languageId) {
		db.delete(Tables.getWords(languageId), null, null);
		db.delete(Tables.getWordPositions(languageId), null, null);
	}

	public static void deleteCustomWord(@NonNull SQLiteDatabase db, int languageId, String word) {
		db.delete(Tables.getWords(languageId), "word = ?", new String[] { word });
		db.delete(Tables.CUSTOM_WORDS, "word = ?", new String[] { word });
	}

	/** BestT9keyboard: see WordStore.removeDuplicateCustomWords(). Must run inside a transaction. */
	public static int removeDuplicateCustomWords(@NonNull SQLiteDatabase db) {
		java.util.LinkedHashMap<String, java.util.ArrayList<Long>> groups = new java.util.LinkedHashMap<>();
		java.util.HashMap<Long, String[]> rows = new java.util.HashMap<>(); // id -> {word, sequence, langId}

		try (android.database.Cursor cursor = db.query(Tables.CUSTOM_WORDS, new String[]{"id", "langId", "word", "sequence"}, null, null, null, null, "id", null)) {
			while (cursor.moveToNext()) {
				long id = cursor.getLong(0);
				long langId = cursor.getLong(1);
				String word = cursor.getString(2);
				if (word == null) {
					continue;
				}
				rows.put(id, new String[]{word, cursor.getString(3), String.valueOf(langId)});
				String key = langId + ":" + word.toLowerCase(java.util.Locale.ROOT);
				java.util.ArrayList<Long> group = groups.get(key);
				if (group == null) {
					group = new java.util.ArrayList<>();
					groups.put(key, group);
				}
				group.add(id);
			}
		}

		int removed = 0;
		for (java.util.ArrayList<Long> group : groups.values()) {
			final String[] first = rows.get(group.get(0));
			final int langId = Integer.parseInt(first[2]);
			final io.github.sspanak.tt9.languages.NaturalLanguage language = io.github.sspanak.tt9.languages.LanguageCollection.getLanguage(langId);

			String currentSequence = null;
			try {
				if (language != null) {
					currentSequence = language.getDigitSequenceForWord(first[0]);
				}
			} catch (Exception ignored) {}

			// keep the copy with the current sequence, otherwise the oldest one
			long keepId = group.get(0);
			for (long id : group) {
				if (currentSequence != null && currentSequence.equals(rows.get(id)[1])) {
					keepId = id;
					break;
				}
			}

			for (long id : group) {
				if (id == keepId) {
					continue;
				}
				try {
					db.delete(Tables.getWords(langId), "position = ?", new String[]{String.valueOf(-id)});
				} catch (android.database.sqlite.SQLiteException ignored) {
					// the dictionary of this language is not loaded
				}
				db.delete(Tables.CUSTOM_WORDS, "id = ?", new String[]{String.valueOf(id)});
				removed++;
			}

			// with a stale sequence the word could not be typed
			if (currentSequence != null && !currentSequence.equals(rows.get(keepId)[1])) {
				android.content.ContentValues values = new android.content.ContentValues();
				values.put("sequence", currentSequence);
				db.update(Tables.CUSTOM_WORDS, values, "id = ?", new String[]{String.valueOf(keepId)});
			}
		}

		return removed;
	}

	public static int purgeCustomWords(@NonNull SQLiteDatabase db, int languageId) {
		String words = Tables.getWords(languageId);
		String positions = Tables.getWordPositions(languageId);

		String repeatingWordsSql = "SELECT GROUP_CONCAT(cw.ROWID) " +
			" FROM " + Tables.CUSTOM_WORDS + " AS cw " +
			" JOIN " + positions + " AS p ON p.sequence = cw.sequence " +
			" JOIN " + words + " AS w " +
				" ON w.position >= p.start AND w.position <= p.`end` " +
				" AND LOWER(w.word) = LOWER(cw.word) " +
			" WHERE cw.langId = ?";

		SQLiteStatement repeatingWordsQuery = CompiledQueryCache.get(db, repeatingWordsSql);
		repeatingWordsQuery.bindLong(1, languageId);
		String repeatingWords = repeatingWordsQuery.simpleQueryForString();

		return db.delete(Tables.CUSTOM_WORDS, "ROWID IN (" + repeatingWords + ")", null);
	}

	public static void deleteWordPairs(@NonNull SQLiteDatabase db, int languageId) {
		db.delete(Tables.getWordPairs(languageId), null, null);
	}

	public static void deleteMindReaderNgrams(@NonNull SQLiteDatabase db, int languageId) {
		db.delete(Tables.getMindReaderNgrams(languageId), null, null);
	}

	public static void deleteMindReaderTokens(@NonNull SQLiteDatabase db, int languageId) {
		db.delete(Tables.getMindReaderTokens(languageId), null, null);
	}
}
