package app.lad.android;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.app.Dialog;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.media.ToneGenerator;
import android.text.InputType;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.function.Consumer;

final class LadAi {
    static final int VOICE_PERMISSION = 743;
    static final int EXPORT_CONVERSATION = 875;
    private final MainActivity app;
    private final LadAiSuggestions suggestions;
    private final JSONArray turns = new JSONArray();
    private LadAssistantStore assistantStore;
    private boolean loaded;
    private LadAssistant.Provider provider;
    private java.util.concurrent.Future<?> generation;
    private LadAssistant.Proposal proposal;
    private String proposalList;
    private long proposalRevision;
    private String proposalListId;
    private String proposalCalendarId;
    private String lastManual = "";
    private boolean performingAction;

    private long contextRevision;
    private int historyStart;
    private boolean sending;
    private boolean transcribing;
    private long recordingStarted = -1;
    private final LadVoice voice = new LadVoice();
    private final LadVoice.SessionLimit voiceLimit = new LadVoice.SessionLimit();
    private LadDictation live;
    private LadStreamingVoice stream;
    private int streamSession;
    private String streamSendKey;
    private EditText activeInput;
    private String dictationBase;
    private Dialog editorDialog;
    private Runnable updateEditor;
    private Runnable voicePermission;
    private String draft = "";
    private String error = "";
    private ThoughtInbox thoughts;

    LadAi(MainActivity app) {
        this.app = app;
        suggestions = new LadAiSuggestions(app);
    }

    void load() { ensureLoaded(); }

    private void ensureLoaded() {
        if (loaded) return;
        loaded = true;
        assistantStore = new LadAssistantStore(app);
        JSONArray history = assistantStore.array("chat");
        for (int i = 0; i + 1 < history.length(); i += 2) {
            JSONObject user = history.optJSONObject(i);
            JSONObject model = history.optJSONObject(i + 1);
            if (user == null || model == null || user.optJSONArray("parts") == null || model.optJSONArray("parts") == null
                || user.optJSONArray("parts").optJSONObject(0) == null || model.optJSONArray("parts").optJSONObject(0) == null) continue;
            if (user.optBoolean("compass")) continue; // Старі автоматичні огляди.
            turns.put(user);
            turns.put(model);
            if (model.optBoolean("conversationEnded")) historyStart = turns.length();
        }
        contextRevision = LadAiContext.revision(app);
    }

    private LadAssistantStore store() {
        ensureLoaded();
        return assistantStore;
    }

    private void saveHistory() {
        JSONArray recent = new JSONArray();
        int end = turns.length() - turns.length() % 2;
        int first = end;
        int budget = 160_000;
        while (first >= Math.max(2, end - 58)) {
            int size = text(turns.optJSONObject(first - 2)).length() + text(turns.optJSONObject(first - 1)).length();
            if (size > budget) break;
            budget -= size;
            first -= 2;
        }
        for (int i = first; i < end; i++) recent.put(turns.optJSONObject(i));
        if (!store().write("chat", recent.length() == 0 ? "" : recent.toString())) {
            app.toast("Не вдалося зберегти історію локально.");
        }
        while (turns.length() > 60 && turns.length() % 2 == 0) {
            turns.remove(0);
            turns.remove(0);
            historyStart = Math.max(0, historyStart - 2);
        }
    }

    void close() {
        if (thoughts != null) thoughts.cancel();
        voiceLimit.clear();
        suggestions.cancel();
        if (provider != null) provider.cancel();
        if (generation != null) generation.cancel(true);
    }

    void updateSuggestions() { suggestions.prefetch(); }

    void thoughtShelf() {
        if (thoughts == null) thoughts = new ThoughtInbox(app, store());
        thoughts.shelf();
    }

    static android.content.SharedPreferences credentials(MainActivity app) {
        return app.getSharedPreferences("gemini_credentials", Context.MODE_PRIVATE);
    }

    private enum VoiceLanguage {
        UKRAINIAN("uk", "Українська"),
        RUSSIAN("ru", "Російська"),
        ENGLISH("en", "Англійська");

        final String code;
        final String title;

        VoiceLanguage(String code, String title) {
            this.code = code;
            this.title = title;
        }
    }

    private static VoiceLanguage voiceLanguage(MainActivity app) {
        String code = credentials(app).getString("voiceLanguage", "uk");
        for (VoiceLanguage language : VoiceLanguage.values()) if (language.code.equals(code)) return language;
        return VoiceLanguage.UKRAINIAN;
    }

    enum VoiceMode {
        LOCAL("Локально на телефоні",
            "Android розпізнає мовлення на телефоні. Потрібна локальна модель вибраної мови."),
        CLOUD_LIVE("Живий текст · Whisper",
            "Поки ти говориш, «Лад» надсилає короткі фрагменти до Cloudflare та підставляє текст у поле."),
        CLOUD_RECORD("Після запису · Whisper",
            "Спочатку «Лад» записує весь голос. Після завершення надсилає запис до Cloudflare для транскрибування.");

        final String label;
        final String description;

        VoiceMode(String label, String description) {
            this.label = label;
            this.description = description;
        }
    }

    static VoiceMode voiceMode(MainActivity app) {
        var prefs = credentials(app);
        String saved = prefs.getString("voiceMode", "");
        for (VoiceMode mode : VoiceMode.values()) if (mode.name().equals(saved)) return mode;
        return prefs.getBoolean("liveDictation", true) ? VoiceMode.LOCAL : VoiceMode.CLOUD_RECORD;
    }

    static void settings(MainActivity app, LinearLayout parent) {
        var preferences = credentials(app);
        LinearLayout body = app.card(parent, "Налаштування ШІ");
        boolean nvidia = usesNvidia(app);
        String[] providers = {"Gemini · Google AI Studio", "NVIDIA NIM · build.nvidia.com"};
        int selected = nvidia ? 1 : 0;
        body.addView(app.action("Провайдер ШІ · " + providers[selected], () -> new android.app.AlertDialog.Builder(app)
            .setTitle("Провайдер ШІ").setSingleChoiceItems(providers, selected, (dialog, which) -> {
                preferences.edit().putString("aiProvider", which == 1 ? "nvidia" : "gemini").apply();
                app.warmAssistantSuggestions();
                dialog.dismiss();
                app.render();
            }).setNegativeButton("Скасувати", null).show()));
        String defaultInstructions = defaultInstructions(app);
        EditText instructions = promptField(app, body, "Інструкції", "Як ШІ має відповідати",
            instructions(app), defaultInstructions);
        EditText suggestionsPrompt = promptField(app, body, "Інструкції для пропозицій ШІ", "Які дії пропонувати",
            preferences.getString(LadAiSuggestions.INSTRUCTIONS_KEY, LadAiSuggestions.INSTRUCTIONS), LadAiSuggestions.INSTRUCTIONS);
        LinearLayout keys = app.column();
        body.addView(keys);
        if (nvidia) {
            String storedNvidiaKey = LadAssistantStore.secret(app, "nvidiaKey");
            EditText nvidiaKey = LadForm.field(app, keys, "Ключ NVIDIA", "nvapi-… із build.nvidia.com",
                storedNvidiaKey, false);
            nvidiaKey.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
            keys.addView(app.label("Nemotron 3.5 Super VL 120B A12B", 14, app.MUTED, false));
            body.addView(app.primary("Зберегти", () -> {
                nvidiaKey.clearFocus();
                if (!LadAssistantStore.setSecret(app, "nvidiaKey", nvidiaKey.getText().toString().trim())) {
                    app.toast("Не вдалося безпечно зберегти ключ NVIDIA.");
                    return;
                }
                saveCommon(app, preferences, instructions, suggestionsPrompt);
            }));
        } else {
            EditText key = LadForm.field(app, keys, "Ключ API", "Ключ із Google AI Studio",
                LadAssistantStore.secret(app, "key"), false);
            key.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
            body.addView(app.primary("Зберегти", () -> {
                key.clearFocus();
                if (!LadAssistantStore.setSecret(app, "key", key.getText().toString().trim())) {
                    app.toast("Не вдалося безпечно зберегти ключ Gemini.");
                    return;
                }
                saveCommon(app, preferences, instructions, suggestionsPrompt);
            }));
        }
        body.addView(app.action("Транскрибування голосу  ›", app::openMicrophoneSettings));
        body.addView(app.action("Синтез голосу  ›", app::openSpeechSettings));
        LinearLayout journal = app.card(parent, "Щоденник · Живий текст");
        EditText journalInstructions = promptField(app, journal, "Інструкція для вичитки",
            "Як NVIDIA має редагувати живу транскрипцію",
            liveJournalInstructions(app), LadNvidiaProvider.LIVE_JOURNAL_INSTRUCTIONS);
        journal.addView(app.primary("Зберегти інструкцію", () -> {
            String value = journalInstructions.getText().toString().trim();
            if (value.isEmpty()) {
                value = LadNvidiaProvider.LIVE_JOURNAL_INSTRUCTIONS;
                journalInstructions.setText(value);
            }
            preferences.edit().putString(LadNvidiaProvider.LIVE_JOURNAL_KEY, value).apply();
            journalInstructions.clearFocus();
            app.toast("Інструкцію для вичитки збережено.");
        }));
        LadAssistantSettings.render(app, parent);
        LadAiContext.settings(app, parent);
    }

    private static void saveCommon(MainActivity app, android.content.SharedPreferences preferences,
                                   EditText instructions, EditText suggestionsPrompt) {
        instructions.clearFocus();
        suggestionsPrompt.clearFocus();
        String custom = suggestionsPrompt.getText().toString().trim();
        if (custom.isEmpty()) custom = LadAiSuggestions.INSTRUCTIONS;
        boolean changed = !custom.equals(preferences.getString(LadAiSuggestions.INSTRUCTIONS_KEY, LadAiSuggestions.INSTRUCTIONS));
        preferences.edit()
            .putString("instructions", instructions.getText().toString().trim())
            .putString(LadAiSuggestions.INSTRUCTIONS_KEY, custom).apply();
        if (changed) LadAiContext.invalidate(app);
        app.warmAssistantSuggestions();
        app.toast("Налаштування ШІ збережено.");
    }

    static String liveJournalInstructions(MainActivity app) {
        String saved = credentials(app).getString(LadNvidiaProvider.LIVE_JOURNAL_KEY, "").trim();
        return saved.isEmpty() ? LadNvidiaProvider.LIVE_JOURNAL_INSTRUCTIONS : saved;
    }

    static boolean usesNvidia(MainActivity app) {
        return "nvidia".equals(credentials(app).getString("aiProvider", "gemini"));
    }

    static String providerName(MainActivity app) {
        return usesNvidia(app) ? "NVIDIA" : "Gemini";
    }

    /** Чи налаштований ключ обраного провайдера (для NVIDIA є вбудований ключ). */
    static boolean aiConfigured(MainActivity app) {
        if (usesNvidia(app)) return true;
        return !LadAssistantStore.secret(app, "key").isEmpty();
    }

    static LadAssistant.Provider newProvider(MainActivity app, String key) {
        return usesNvidia(app) ? new LadNvidiaProvider(LadAssistantStore.secret(app, "nvidiaKey"))
            : new LadGeminiProvider(key);
    }

    private static String defaultInstructions(MainActivity app) {
        try (var stream = app.getAssets().open("lad-gemini-instructions.txt");
             var reader = new java.util.Scanner(stream, "UTF-8")) {
            reader.useDelimiter("\\A");
            return reader.hasNext() ? reader.next().trim() : "";
        } catch (java.io.IOException error) {
            android.util.Log.w("LadAi", "Default instructions unavailable", error);
            return "";
        }
    }

    private static String instructions(MainActivity app) {
        String saved = credentials(app).getString("instructions", "");
        return saved.trim().isEmpty() ? defaultInstructions(app) : saved;
    }

    private static EditText promptField(MainActivity app, LinearLayout parent, String title, String hint,
                                        String value, String defaultValue) {
        EditText field = LadForm.field(app, parent, title, hint, value, true);
        field.setMinLines(2);
        field.setMaxLines(2);
        field.setOnFocusChangeListener((view, focused) -> {
            field.setMinLines(focused ? 5 : 2);
            field.setMaxLines(focused ? 8 : 2);
        });

        LinearLayout actions = app.row();
        var clipboard = app.getSystemService(android.content.ClipboardManager.class);
        actions.addView(app.action("Копіювати", () -> {
            clipboard.setPrimaryClip(android.content.ClipData.newPlainText(title, field.getText().toString()));
        }), new LinearLayout.LayoutParams(0, -2, 1));
        actions.addView(app.action("Вставити", () -> {
            var clip = clipboard.getPrimaryClip();
            CharSequence text = clip != null && clip.getItemCount() > 0 ? clip.getItemAt(0).getText() : null;
            if (text == null || text.length() == 0) {
                app.toast("У буфері обміну немає тексту");
                return;
            }
            field.setText(text.toString());
            field.setSelection(field.length());
        }), new LinearLayout.LayoutParams(0, -2, 1));
        actions.addView(app.action("Стандартні", () -> {
            field.setText(defaultValue);
            field.setSelection(0);
        }), new LinearLayout.LayoutParams(0, -2, 1));
        parent.addView(actions);
        return field;
    }

    static void microphoneSettings(MainActivity app, LinearLayout parent) {
        LinearLayout recognition = app.card(parent, "Транскрибування голосу");
        var prefs = credentials(app);
        RadioGroup modes = new RadioGroup(app);
        VoiceMode[] modeOptions = VoiceMode.values();
        VoiceMode currentMode = voiceMode(app);
        for (VoiceMode mode : modeOptions) {
            RadioButton choice = new RadioButton(app);
            choice.setId(View.generateViewId());
            choice.setText(mode.label);
            choice.setMinimumHeight(app.dp(48));
            LadForm.styleCheck(app, choice);
            modes.addView(choice);
            if (mode == currentMode) modes.check(choice.getId());
        }
        recognition.addView(modes);
        var description = app.label(currentMode.description, 14, app.MUTED, false);
        recognition.addView(description);
        modes.setOnCheckedChangeListener((group, id) -> {
            int index = group.indexOfChild(group.findViewById(id));
            if (index < 0) return;
            VoiceMode mode = modeOptions[index];
            prefs.edit().putString("voiceMode", mode.name()).apply();
            description.setText(mode.description);
        });

        app.space(recognition, 12);
        recognition.addView(app.label("Мова розпізнавання", 16, app.INK, true));
        RadioGroup languages = new RadioGroup(app);
        VoiceLanguage[] options = VoiceLanguage.values();
        VoiceLanguage current = voiceLanguage(app);
        for (VoiceLanguage language : options) {
            RadioButton choice = new RadioButton(app);
            choice.setId(View.generateViewId());
            choice.setText(language.title);
            choice.setTextSize(15);
            choice.setMinimumHeight(app.dp(48));
            choice.setPaddingRelative(app.dp(6), 0, app.dp(10), 0);
            LadForm.styleCheck(app, choice);
            languages.addView(choice, new RadioGroup.LayoutParams(-1, -2));
            if (current == language) languages.check(choice.getId());
        }
        recognition.addView(languages);
        languages.setOnCheckedChangeListener((group, id) -> {
            int index = group.indexOfChild(group.findViewById(id));
            if (index >= 0) prefs.edit().putString("voiceLanguage", options[index].code).apply();
        });
        if (LadDictation.canDownload(app)) {
            recognition.addView(app.action("Завантажити локальну мовну модель",
                () -> LadDictation.downloadModel(app, speechLanguage(app), app::toast)));
        }
        EditText maximum = LadForm.field(app, recognition, "Максимальна тривалість запису, хв", "1–60",
            Integer.toString(LadVoice.limitMinutes(app)), false);
        maximum.setInputType(InputType.TYPE_CLASS_NUMBER);
        recognition.addView(app.action("Зберегти тривалість", () -> {
            int minutes;
            try { minutes = Integer.parseInt(maximum.getText().toString().trim()); }
            catch (NumberFormatException invalid) { minutes = 0; }
            if (minutes < 1 || minutes > LadVoice.MAX_MINUTES) {
                maximum.setError("Вкажи тривалість від 1 до " + LadVoice.MAX_MINUTES + " хв.");
                return;
            }
            prefs.edit().putInt(LadVoice.LIMIT_MINUTES, minutes).apply();
            app.toast("Тривалість запису збережено.");
        }));

        LinearLayout cloud = app.card(parent, "Cloudflare Whisper");
        EditText account = LadForm.field(app, cloud, "Cloudflare Account ID", "32 символи",
            prefs.getString("voiceAccount", ""), false);
        EditText token = LadForm.field(app, cloud, "API-токен", "Токен із дозволом Workers AI",
            LadAssistantStore.secret(app, "voiceToken"), false);
        token.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        cloud.addView(app.primary("Зберегти доступ Whisper", () -> {
            String id = account.getText().toString().trim();
            if (!id.isEmpty() && !id.matches("[a-fA-F0-9]{32}")) {
                account.setError("Введи Cloudflare Account ID");
                return;
            }
            if (!LadAssistantStore.setSecret(app, "voiceToken", token.getText().toString().trim())) {
                app.toast("Не вдалося безпечно зберегти токен Whisper.");
                return;
            }
            prefs.edit().putString("voiceAccount", id).apply();
            app.toast("Доступ Whisper збережено.");
        }));
        LinearLayout storage = app.card(parent, "Файли розпізнавання");
        storage.addView(app.action("Очистити тимчасові аудіофайли", () -> {
            int deleted = LadVoice.clearAudioCache(app.getCacheDir());
            app.toast(deleted == 0 ? "Тимчасових аудіофайлів для видалення немає." : "Видалено аудіофайлів: " + deleted);
        }));
        storage.addView(app.label("Завантажені мовні моделі зберігає служба розпізнавання Android.", 14, app.MUTED, false));
        storage.addView(app.action("Керувати мовними моделями в Android", () -> {
            try {
                app.startActivity(new android.content.Intent(android.provider.Settings.ACTION_VOICE_INPUT_SETTINGS));
            } catch (android.content.ActivityNotFoundException unavailable) {
                app.startActivity(new android.content.Intent(android.provider.Settings.ACTION_SETTINGS));
            }
        }));
    }

    void header(LinearLayout root) {
        LinearLayout header = app.row();
        header.setPadding(app.dp(16), app.dp(9), app.dp(16), app.dp(8));
        ImageView symbol = new ImageView(app);
        symbol.setImageResource(R.drawable.lad_chat_spark);
        symbol.setImageTintList(ColorStateList.valueOf(app.GREEN));
        symbol.setScaleType(ImageView.ScaleType.CENTER);
        symbol.setBackground(app.shape(app.SOFT, 16));
        header.addView(symbol, new LinearLayout.LayoutParams(app.dp(44), app.dp(44)));
        LinearLayout titles = app.column();
        titles.setPaddingRelative(app.dp(12), 0, app.dp(8), 0);
        var title = app.label("ШІ", 24, app.INK, true);
        title.setAccessibilityHeading(true);
        titles.addView(title);
        header.addView(titles, new LinearLayout.LayoutParams(0, -2, 1));
        if (credentials(app).getBoolean("showThoughts", true)) {
            header.addView(app.action("Думки", () -> {
                if (working() || recording() || app.journalMic != null) {
                    app.toast("Спочатку заверши поточну дію.");
                    return;
                }
                if (thoughts == null) thoughts = new ThoughtInbox(app, store());
                thoughts.open();
            }));
        }
        header.addView(iconButton(R.drawable.lad_settings, "Налаштувати ШІ", app::openAiSettings),
            iconSize());
        root.addView(header);
    }

    void render(LinearLayout body, LinearLayout root) {
        ensureLoaded();
        String key = LadAssistantStore.secret(app, "key");
        boolean configured = aiConfigured(app);
        boolean manualConversation = false;
        suggestions.hide();
        if (turns.length() == 0) {
            body.setGravity(Gravity.CENTER_VERTICAL);
            if (!configured) emptyState(body);
        } else {
            for (int i = 0; i < turns.length(); i++) {
                JSONObject turn = turns.optJSONObject(i);
                boolean mine = turn.optString("role").equals("user");
                if (mine) manualConversation = true;
                String raw = turn.optJSONArray("parts").optJSONObject(0).optString("text");
                addMessage(body, mine, mine ? raw : LadMarkdown.render(raw));
                if (turn.optBoolean("conversationEnded")) {
                    View divider = new View(app);
                    divider.setBackgroundColor(LadForm.mix(app.PAPER, app.MUTED, .35f));
                    body.addView(divider, new LinearLayout.LayoutParams(-1, app.dp(1)));
                    app.space(body, 12);
                    manualConversation = false;
                }
            }
        }
        if (configured && !manualConversation) suggestions.render(body);
        if (sending) {
            LinearLayout pending = app.column();
            pending.setPadding(app.dp(14), app.dp(12), app.dp(14), app.dp(8));
            pending.setBackground(border(app.WHITE, 20));
            pending.addView(waiting(app, providerName(app) + " готує відповідь…"));
            var cancel = app.action("Скасувати", this::cancelGeneration);
            var position = new LinearLayout.LayoutParams(-2, -2);
            position.gravity = Gravity.END;
            pending.addView(cancel, position);
            body.addView(pending);
        }
        if (proposal != null) showProposal(body);
        if (turns.length() > 1 && !working()) body.addView(app.action("Нова розмова", this::newConversation));
        if (turns.length() > 0 && !working()) body.addView(app.action("Експорт розмови", this::exportConversation));
        if (!lastManual.isEmpty() && !working() && proposal == null && turns.length() >= 2) {
            body.addView(app.action("Згенерувати відповідь ще раз", () -> {
                String message = lastManual;
                turns.remove(turns.length() - 1);
                turns.remove(turns.length() - 1);
                historyStart = Math.min(historyStart, turns.length());
                saveHistory();
                send(key, message);
            }));
        }
        if (!configured) return;

        LinearLayout dock = app.column();
        dock.setPadding(app.dp(14), app.dp(4), app.dp(14), app.dp(8));
        dock.setBackgroundColor(app.PAPER);
        LinearLayout surface = app.column();
        surface.setPadding(app.dp(4), app.dp(4), app.dp(4), app.dp(4));
        surface.setBackground(border(app.WHITE, 24));
        LinearLayout status = app.row();
        dock.addView(status);
        dock.addView(surface);
        LinearLayout row = app.row();
        row.setGravity(Gravity.BOTTOM);
        surface.addView(row);
        if (turns.length() > 0) {
            ImageButton clear = iconButton(R.drawable.lad_chat_trash, "Очистити переписку", this::clearConversation);
            clear.setEnabled(!working() && !recording());
            clear.setAlpha(clear.isEnabled() ? 1f : .45f);
            row.addView(clear, iconSize());
        }
        EditText input = messageInput();
        input.setMaxLines(7);
        activeInput = input;
        input.setMinHeight(app.dp(48));
        row.addView(input, new LinearLayout.LayoutParams(0, -2, 1));

        ImageButton expand = iconButton(R.drawable.lad_chat_expand,
            "Розгорнути поле на весь екран", () -> fullEditor(key, input));
        LinearLayout.LayoutParams expandParams = iconSize();
        expandParams.gravity = Gravity.END;
        dock.addView(expand, 0, expandParams);
        ChatActions actions = new ChatActions(key, input, false);
        row.addView(actions.row);
        Runnable sync = () -> {
            actions.sync();
            expand.setVisibility(!working() && !recording()
                && (input.hasFocus() || !draft.isEmpty()) ? View.VISIBLE : View.GONE);
        };
        updateStatus(status);
        watchDraft(input, sync);
        input.setOnFocusChangeListener((view, focused) -> sync.run());
        sync.run();
        root.addView(dock);
    }

    private void emptyState(LinearLayout body) {
        LinearLayout empty = app.column();
        empty.setGravity(Gravity.CENTER);
        empty.setPadding(app.dp(20), app.dp(22), app.dp(20), app.dp(22));
        GradientDrawable panel = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
            new int[]{app.SOFT, app.WHITE});
        panel.setCornerRadius(app.dp(25));
        panel.setStroke(app.dp(1), LadForm.mix(app.WHITE, app.MUTED, .16f));
        empty.setBackground(panel);
        ImageView spark = new ImageView(app);
        spark.setImageResource(R.drawable.lad_chat_spark);
        spark.setImageTintList(ColorStateList.valueOf(app.GREEN));
        spark.setScaleType(ImageView.ScaleType.FIT_CENTER);
        spark.setPadding(app.dp(12), app.dp(12), app.dp(12), app.dp(12));
        spark.setBackground(app.shape(app.WHITE, 18));
        empty.addView(spark, new LinearLayout.LayoutParams(app.dp(58), app.dp(58)));
        app.space(empty, 12);
        var title = app.label("Підключи " + providerName(app), 23, app.INK, true);
        title.setGravity(Gravity.CENTER);
        empty.addView(title);
        app.space(empty, 5);
        var description = app.label("Додай API-ключ у налаштуваннях ШІ.", 15, app.MUTED, false);
        description.setGravity(Gravity.CENTER);
        empty.addView(description);
        app.space(empty, 12);
        empty.addView(app.primary("Налаштувати ШІ", app::openAiSettings));
        body.addView(empty);
    }

    private void addMessage(LinearLayout body, boolean mine, CharSequence content) {
        LinearLayout line = app.row();
        line.setGravity(Gravity.BOTTOM);
        LinearLayout bubble = app.column();
        bubble.setBackground(border(mine ? app.SOFT : app.WHITE, 20));
        bubble.setPadding(app.dp(14), app.dp(10), app.dp(14), app.dp(12));
        LinearLayout heading = app.row();
        heading.addView(app.label(mine ? "Ти" : providerName(app), 12, app.MUTED, true),
            new LinearLayout.LayoutParams(0, -2, 1));
        if (!mine) heading.addView(iconButton(android.R.drawable.ic_lock_silent_mode_off,
            "Озвучити відповідь", () -> app.speech.speak(content)), iconSize());
        bubble.addView(heading);
        app.space(bubble, 4);
        var message = app.label("", 16, app.INK, false);
        message.setLineSpacing(app.dp(3), 1f);
        message.setText(content);
        message.setOnLongClickListener(view -> { messageActions(content, mine); return true; });
        bubble.addView(message);
        int screenWidth = app.dp(app.getResources().getConfiguration().screenWidthDp);
        int availableWidth = screenWidth - body.getPaddingLeft() - body.getPaddingRight();
        int bubbleWidth = Math.min(screenWidth * 5 / 6, availableWidth);
        line.setGravity(Gravity.BOTTOM | (mine ? Gravity.END : Gravity.START));
        line.addView(bubble, new LinearLayout.LayoutParams(bubbleWidth, -2));
        body.addView(line);
        app.space(body, 10);
    }

    private void fullEditor(String key, EditText target) {
        if (editorDialog != null || working() || recording()) return;
        Dialog dialog = new Dialog(app, android.R.style.Theme_Material_NoActionBar);
        LinearLayout editor = app.column();
        editor.setBackgroundColor(app.PAPER);
        editor.setPadding(app.dp(16), app.dp(8), app.dp(16), app.dp(12));
        LinearLayout top = app.row();
        top.addView(iconButton(R.drawable.lad_chat_close, "Закрити редактор", dialog::dismiss), iconSize());
        var title = app.label("Повідомлення", 22, app.INK, true);
        title.setAccessibilityHeading(true);
        title.setPaddingRelative(app.dp(8), 0, 0, 0);
        top.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        editor.addView(top);
        app.space(editor, 8);

        LinearLayout paper = app.column();
        paper.setBackground(border(app.WHITE, 24));
        paper.setPadding(app.dp(6), app.dp(6), app.dp(6), app.dp(6));
        editor.addView(paper, new LinearLayout.LayoutParams(-1, 0, 1));
        EditText input = messageInput();
        paper.addView(input, new LinearLayout.LayoutParams(-1, 0, 1));
        activeInput = input;
        LinearLayout status = app.row();
        paper.addView(status);
        ChatActions actions = new ChatActions(key, input, true);
        actions.row.setGravity(Gravity.END);
        paper.addView(actions.row, new LinearLayout.LayoutParams(-1, -2));
        editorDialog = dialog;
        updateEditor = () -> { actions.sync(); updateStatus(status); };
        watchDraft(input, actions::sync);
        updateEditor.run();
        dialog.setOnDismissListener(d -> {
            editorDialog = null;
            updateEditor = null;
            voicePermission = null;
            if (recording()) cancelRecording();
            activeInput = target;
            target.setText(draft);
        });
        dialog.setContentView(editor);
        dialog.show();
        var window = dialog.getWindow();
        window.setLayout(-1, -1);
        window.setStatusBarColor(app.PAPER);
        window.setNavigationBarColor(app.PAPER);
        window.getDecorView().setSystemUiVisibility(app.getWindow().getDecorView().getSystemUiVisibility());
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        input.requestFocus();
        input.setSelection(input.length());
    }

    private EditText messageInput() {
        EditText input = new EditText(app);
        input.setText(draft);
        input.setTextSize(16);
        input.setTextColor(app.INK);
        input.setHintTextColor(app.MUTED);
        input.setHint("Повідомлення");
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
            | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setGravity(Gravity.TOP | Gravity.START);
        input.setPadding(app.dp(11), app.dp(13), app.dp(8), app.dp(11));
        input.setBackgroundColor(Color.TRANSPARENT);
        return input;
    }

    private void watchDraft(EditText input, Runnable sync) {
        input.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
            public void onTextChanged(CharSequence text, int start, int before, int count) {
                draft = text.toString();
                sync.run();
            }
            public void afterTextChanged(Editable text) {}
        });
    }

    private final class ChatActions {
        final LinearLayout row = app.row();
        final EditText input;
        final boolean expanded;
        final ImageButton microphone;
        final ImageButton send;
        final ImageButton stop;
        android.animation.ObjectAnimator pulse;

        ChatActions(String key, EditText input, boolean expanded) {
            this.input = input;
            this.expanded = expanded;
            stop = iconButton(R.drawable.lad_chat_close, "Скасувати запис", LadAi.this::cancelRecording);
            microphone = iconButton(R.drawable.lad_chat_mic, "Записати голос", () -> requestRecording());
            send = iconButton(R.drawable.lad_chat_send, "Надіслати повідомлення", () -> {
                if (recording()) finishRecording(key);
                else send(key, draft.trim());
            });
            row.addView(stop, iconSize());
            row.addView(microphone, iconSize());
            row.addView(send, iconSize());
            send.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                @Override public void onViewAttachedToWindow(View view) { sync(); }
                @Override public void onViewDetachedFromWindow(View view) { stopPulse(); }
            });
        }

        private void stopPulse() {
            if (pulse == null) return;
            pulse.cancel();
            pulse = null;
            send.setScaleX(1f);
            send.setScaleY(1f);
        }

        void sync() {
            boolean recording = recordingStarted >= 0;
            boolean text = !draft.trim().isEmpty();
            boolean busy = working();
            input.setEnabled(!busy && !recording);
            microphone.setVisibility(!recording && (expanded || !text) ? View.VISIBLE : View.GONE);
            send.setVisibility(recording || expanded || text ? View.VISIBLE : View.GONE);
            stop.setVisibility(recording ? View.VISIBLE : View.GONE);
            microphone.setEnabled(!busy);
            send.setEnabled(!busy && (recording || text));
            send.setContentDescription(recording ? "Завершити запис" : "Надіслати повідомлення");
            send.setImageResource(recording ? R.drawable.lad_chat_stop : R.drawable.lad_chat_send);
            send.setImageTintList(ColorStateList.valueOf(recording ? app.ON_PRIMARY
                : Color.luminance(app.GREEN) > .20f ? 0xFF17141C : Color.WHITE));
            send.setBackgroundTintList(ColorStateList.valueOf(recording
                ? LadForm.mix(app.WHITE, 0xFFB3261E, .14f) : app.GREEN));
            if (!recording) stopPulse();
            else if (pulse == null && send.isAttachedToWindow()) pulse = MainActivity.startMicPulse(send);
            send.setAlpha(send.isEnabled() ? 1f : .38f);
            microphone.setAlpha(busy ? .38f : 1f);
        }
    }

    ImageButton iconButton(int icon, String label, Runnable click) {
        ImageButton button = new ImageButton(app, null, android.R.attr.borderlessButtonStyle);
        int fill = app.SOFT;
        int ink = app.GREEN;
        if (icon == R.drawable.lad_chat_send) {
            fill = app.GREEN;
            ink = Color.luminance(fill) > .20f ? 0xFF17141C : Color.WHITE;
        } else if (icon == R.drawable.lad_chat_stop) {
            ink = Color.luminance(app.WHITE) < .35 ? 0xFFFFB3B9 : 0xFFA82B43;
            fill = LadForm.mix(app.WHITE, ink, .14f);
        } else if (icon != R.drawable.lad_chat_mic) {
            fill = Color.TRANSPARENT;
        }
        if (icon != R.drawable.lad_chat_send) {
            int surface = fill == Color.TRANSPARENT ? app.PAPER : fill;
            float light = Color.luminance(surface);
            float glyphLight = Color.luminance(ink);
            if ((Math.max(light, glyphLight) + .05f) / (Math.min(light, glyphLight) + .05f) < 3f) {
                ink = LadForm.mix(ink, app.INK, .55f);
            }
        }
        var glyph = app.getDrawable(icon).mutate();
        glyph.setTint(ink);
        button.setImageDrawable(glyph);
        button.setAdjustViewBounds(false);
        button.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int pad = app.dp(icon == R.drawable.lad_chat_send ? 10 : 12);
        button.setPadding(pad, pad, pad, pad);
        // Мікрофон і стоп — ідеальне коло, як у швидкому додаванні (rad 18 на 48dp
        // виглядає «восьмикутником» зі зрізаними кутами під час запису).
        int radius = icon == R.drawable.lad_chat_mic || icon == R.drawable.lad_chat_stop ? 100 : 18;
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(Color.argb(35,
            Color.red(ink), Color.green(ink), Color.blue(ink))), app.shape(fill, radius),
            app.shape(Color.WHITE, radius)));
        button.setContentDescription(label);
        button.setOnClickListener(v -> click.run());
        return button;
    }

    private LinearLayout.LayoutParams iconSize() {
        return new LinearLayout.LayoutParams(app.dp(48), app.dp(48));
    }

    private GradientDrawable border(int fill, int radius) {
        GradientDrawable background = app.shape(fill, radius);
        background.setStroke(app.dp(1), LadForm.mix(fill, app.MUTED, .19f));
        return background;
    }

    static LinearLayout waiting(MainActivity app, String message) {
        LinearLayout panel = app.column();
        var label = app.label(message, 14, app.MUTED, false);
        label.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        panel.addView(label);
        app.space(panel, 8);
        var progress = new com.google.android.material.progressindicator.LinearProgressIndicator(app);
        progress.setTrackThickness(app.dp(4));
        progress.setTrackCornerRadius(app.dp(2));
        progress.setIndicatorColor(app.GREEN);
        progress.setTrackColor(app.SOFT);
        progress.setIndeterminate(true);
        progress.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        panel.addView(progress, new LinearLayout.LayoutParams(-1, -2));
        return panel;
    }

    private void updateStatus(LinearLayout status) {
        status.removeAllViews();
        boolean recording = recordingStarted >= 0;
        if (!recording && (sending || !working() && error.isEmpty())) {
            status.setVisibility(View.GONE);
            return;
        }
        status.setVisibility(View.VISIBLE);
        status.setPadding(app.dp(9), app.dp(4), app.dp(9), app.dp(6));
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        if (recording) {
            View dot = new View(app);
            dot.setBackground(app.shape(0xFFD74259, 6));
            var position = new LinearLayout.LayoutParams(app.dp(9), app.dp(9));
            position.setMarginEnd(app.dp(8));
            status.addView(dot, position);
            animateRecording(dot);
            status.addView(app.label("Запис · " + voiceLanguage(app).title, 14, app.INK, true));
            var timer = app.label("00:00", 14, app.INK, true);
            timer.setTypeface(android.graphics.Typeface.MONOSPACE);
            timer.setPaddingRelative(app.dp(8), 0, 0, 0);
            status.addView(timer);
            timer.post(new Runnable() {
                @Override public void run() {
                    if (!timer.isAttachedToWindow() || recordingStarted < 0) return;
                    long elapsed = SystemClock.elapsedRealtime() - recordingStarted;
                    long seconds = elapsed / 1000;
                    timer.setText(String.format(java.util.Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60));
                    timer.postDelayed(this, 1000 - elapsed % 1000);
                }
            });
        } else if (working()) {
            var progress = new ProgressBar(app, null, android.R.attr.progressBarStyleSmall);
            progress.setIndeterminateTintList(ColorStateList.valueOf(app.GREEN));
            var position = new LinearLayout.LayoutParams(app.dp(22), app.dp(22));
            position.setMarginEnd(app.dp(8));
            status.addView(progress, position);
            status.addView(app.label(transcribing ? "Розшифровуємо аудіо…" : "Виконуємо дію…",
                14, app.MUTED, false), new LinearLayout.LayoutParams(0, -2, 1));
        } else {
            status.addView(app.label(error, 14, app.MUTED, false));
        }
    }

    private void messageActions(CharSequence message, boolean mine) {
        LinearLayout body = app.column();
        LadForm menu = new LadForm(app, "Дії з повідомленням", body);
        menu.primary.setText("Копіювати");
        if (!mine) {
            boolean playing = app.speech.isSpeaking();
            body.addView(app.action(playing ? "Зупинити озвучення" : "Озвучити", () -> {
                menu.dismiss();
                if (playing) app.speech.stop();
                else app.speech.speak(message);
            }));
        }
        menu.primary.setOnClickListener(view -> {
            var clipboard = app.getSystemService(android.content.ClipboardManager.class);
            clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Повідомлення", message.toString()));
            menu.dismiss();
        });
        body.addView(app.action("Виділити фрагмент", () -> {
            menu.dismiss();
            LinearLayout content = app.column();
            var text = app.label("", 16, app.INK, false);
            text.setText(message);
            text.setTextIsSelectable(true);
            content.addView(text);
            LadForm selection = new LadForm(app, "Виділити текст", content);
            selection.primary.setVisibility(android.view.View.GONE);
            selection.secondary.setText("Закрити");
            selection.show();
        }));
        menu.show();
    }

    void weatherDraft(String question) {
        if (working() || recording()) { app.toast("Спочатку заверши поточний запит."); return; }
        draft = draft.isBlank() ? question : draft + "\n" + question;
        app.navigate(7);
    }

    void newConversation() {
        if (working() || recording()) return;
        ensureLoaded();
        historyStart = turns.length();
        JSONObject last = turns.optJSONObject(historyStart - 1);
        if (last != null) {
            LadData.put(last, "conversationEnded", true);
            saveHistory();
        }
        proposal = null;
        lastManual = "";
        draft = "";
        error = "";
        app.toast("Нові повідомлення підуть без попереднього контексту.");
        app.refreshAi();
    }

    void clearConversation() {
        if (working() || recording()) return;
        ensureLoaded();
        LinearLayout body = app.column();
        LadForm form = new LadForm(app, "Очистити переписку?", body);
        form.primary.setText("Очистити");
        form.primary.setOnClickListener(view -> {
            while (turns.length() > 0) turns.remove(turns.length() - 1);
            historyStart = 0;
            proposal = null;
            lastManual = "";
            saveHistory();
            error = "";
            form.dismiss();
            app.refreshAi();
        });
        form.show();
    }

    /** Експорт історії розмови у текстовий/Markdown файл. */
    private void exportConversation() {
        if (turns.length() == 0) {
            app.toast("Розмови порожня.");
            return;
        }
        String markdown = conversationToMarkdown();
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.setType("text/markdown");
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        String fileName = "Лад-розмова-" + java.time.LocalDate.now() + ".md";
        intent.putExtra(Intent.EXTRA_TITLE, fileName);
        app.startActivityForResult(intent, EXPORT_CONVERSATION);
        pendingExportMarkdown = markdown;
    }

    private String pendingExportMarkdown;

    void handleExportResult(Uri file) {
        if (file == null || pendingExportMarkdown == null) return;
        try (var output = app.getContentResolver().openOutputStream(file, "wt");
             var writer = new java.io.BufferedWriter(new java.io.OutputStreamWriter(output, java.nio.charset.StandardCharsets.UTF_8))) {
            writer.write(pendingExportMarkdown);
            app.toast("Розмову збережено.");
        } catch (Exception error) {
            app.toast("Не вдалося зберегти розмову.");
        } finally {
            pendingExportMarkdown = null;
        }
    }

    private String conversationToMarkdown() {
        StringBuilder sb = new StringBuilder();
        sb.append("# Розмова із «Лад» (ШІ)\n");
        sb.append("Дата: ").append(java.time.LocalDate.now()).append("\n\n");
        for (int i = 0; i < turns.length(); i++) {
            JSONObject turn = turns.optJSONObject(i);
            if (turn == null) continue;
            String role = turn.optString("role");
            JSONArray parts = turn.optJSONArray("parts");
            String text = parts != null && parts.length() > 0 ? parts.optJSONObject(0).optString("text", "") : "";
            if (text.isEmpty()) continue;
            sb.append("## ").append(role.equals("user") ? "Ти" : LadAi.providerName(app)).append("\n\n");
            sb.append(text).append("\n\n");
            if (turn.optBoolean("conversationEnded")) {
                sb.append("---\n\n");
            }
        }
        return sb.toString();
    }

    void cancelRecording() {
        voicePermission = null;
        if (!recording()) return;
        if (stream != null) {
            streamSession++;
            stream.cancel();
            stream = null;
            streamSendKey = null;
            transcribing = false;
            setDictationDraft(dictationBase);
        } else if (live != null) {
            live.cancel();
            live = null;
            transcribing = false;
            setDictationDraft(dictationBase);
        } else voice.cancel();
        refreshRecordingUi();
    }

    void onVoicePermission(boolean granted) {
        Runnable start = voicePermission;
        voicePermission = null;
        if (start == null) return;
        if (granted) start.run();
        else {
            error = "Для запису потрібен дозвіл на мікрофон.";
            refreshRecordingUi();
        }
    }

    private boolean recording() { return live != null || stream != null || voice.recording(); }

    private void setDictationDraft(String text) {
        draft = text;
        if (activeInput != null) {
            activeInput.setText(text);
            activeInput.setSelection(activeInput.length());
        }
    }

    private boolean working() {
        return sending || transcribing || performingAction;
    }

    private void requestRecording() {
        if (working() || recording() || voicePermission != null) return;
        if (voiceMode(app) != VoiceMode.LOCAL && !whisperConfigured(app)) {
            if (editorDialog != null) editorDialog.dismiss();
            app.openMicrophoneSettings();
            return;
        }
        if (app.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            voicePermission = this::startRecording;
            app.requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO}, VOICE_PERMISSION);
        } else startRecording();
    }

    private void startRecording() {
        if (working() || recording()) return;
        switch (voiceMode(app)) {
            case LOCAL -> startDictation();
            case CLOUD_LIVE -> startCloudDictation();
            case CLOUD_RECORD -> startWhisperRecording();
        }
    }

    private void startWhisperRecording() {
        try {
            voice.start(app);
            error = "";
        } catch (Exception failure) {
            error = "Не вдалося ввімкнути мікрофон.";
        }
        refreshRecordingUi();
    }

    private void startDictation() {
        dictationBase = draft;
        error = "";
        try {
            VoiceLanguage language = voiceLanguage(app);
            live = new LadDictation(app, language.code, text -> {
                String original = dictationBase;
                setDictationDraft(text.isEmpty() ? original : original.isBlank() ? text : original + " " + text);
            }, message -> {
                live = null;
                showDictationFailure(message);
            });
            live.listen();
        } catch (RuntimeException unavailable) {
            live = null;
            showDictationFailure("Локальна служба диктування Android недоступна.");
        }
        refreshRecordingUi();
    }

    private void showDictationFailure(String message) {
        error = message;
        refreshRecordingUi();
        boolean cloud = whisperConfigured(app);
        boolean download = LadDictation.canDownload(app);
        if (!cloud && !download) return;
        LinearLayout body = app.column();
        body.addView(app.label(message, 15, app.INK, false));
        LadForm form = new LadForm(app, "Розпізнавання голосу", body);
        if (download) body.addView(app.action("Завантажити модель Android", () -> {
            form.dismiss();
            LadDictation.downloadModel(app, speechLanguage(app), app::toast);
        }));
        if (cloud) {
            app.space(body, 8);
            body.addView(app.label("У живому режимі аудіо надсилається в Cloudflare приблизно кожні 4 секунди.", 14, app.MUTED, false));
            body.addView(app.action("Записати для Whisper", () -> {
                form.dismiss();
                if (!working() && !recording()) startWhisperRecording();
            }));
        }
        form.primary.setVisibility(cloud ? View.VISIBLE : View.GONE);
        form.primary.setText("Диктувати наживо");
        form.primary.setOnClickListener(v -> {
            form.dismiss();
            if (!working() && !recording()) startCloudDictation();
        });
        form.show();
    }

    private void startCloudDictation() {
        int session = ++streamSession;
        dictationBase = draft;
        streamSendKey = null;
        error = "";
        stream = streamingVoice(app, fragment -> {
            if (session != streamSession) return;
            setDictationDraft(draft.isBlank() ? fragment : draft.stripTrailing() + " " + fragment);
        }, message -> {
            if (session != streamSession) return;
            recognitionTone(false);
            stream = null;
            streamSendKey = null;
            transcribing = false;
            error = message;
            refreshRecordingUi();
        }, () -> {
            if (session != streamSession) return;
            stream = null;
            transcribing = false;
            String key = streamSendKey;
            streamSendKey = null;
            if (key != null) recognitionTone(!draft.equals(dictationBase));
            if (key != null && !draft.equals(dictationBase)) sendRecording(key, draft.trim());
            else refreshRecordingUi();
        });
        try { stream.start(); }
        catch (RuntimeException problem) {
            stream.cancel();
            stream = null;
            error = "Не вдалося ввімкнути мікрофон.";
        }
        refreshRecordingUi();
    }

    static LadStreamingVoice streamingVoice(MainActivity app, Consumer<String> update, Consumer<String> failure, Runnable drained) {
        return streamingVoice(app, false, update, failure, drained);
    }

    static LadStreamingVoice streamingVoice(MainActivity app, boolean filterSilence, Consumer<String> update,
                                           Consumer<String> failure, Runnable drained) {
        var prefs = credentials(app);
        return new LadStreamingVoice(app, prefs.getString("voiceAccount", ""), LadAssistantStore.secret(app, "voiceToken"),
            speechLanguage(app), filterSilence, update, failure, drained);
    }

    static boolean whisperConfigured(MainActivity app) {
        var prefs = credentials(app);
        return !prefs.getString("voiceAccount", "").isEmpty() && !LadAssistantStore.secret(app, "voiceToken").isEmpty();
    }

    static String speechLanguage(MainActivity app) { return voiceLanguage(app).code; }

    static String transcribeNote(MainActivity app, java.io.File file) throws Exception {
        var prefs = credentials(app);
        return LadVoice.transcribe(file, prefs.getString("voiceAccount", ""),
            LadAssistantStore.secret(app, "voiceToken"), speechLanguage(app));
    }

    private void refreshRecordingUi() {
        boolean active = recording() && !transcribing;
        if (active && recordingStarted < 0) {
            recordingStarted = SystemClock.elapsedRealtime();
            voiceLimit.start(app, () -> finishRecording(LadAssistantStore.secret(app, "key")));
            app.quickBeep(ToneGenerator.TONE_PROP_BEEP);
        } else if (!active && recordingStarted >= 0) {
            recordingStarted = -1;
            voiceLimit.clear();
            app.quickBeep(ToneGenerator.TONE_PROP_BEEP2);
        }
        if (updateEditor != null) updateEditor.run();
        else app.refreshAi();
    }

    private void finishRecording(String key) {
        if (working() || !recording()) return;
        if (stream != null) {
            streamSendKey = key;
            transcribing = true;
            stream.stop();
            refreshRecordingUi();
            return;
        }
        if (live != null) {
            LadDictation current = live;
            transcribing = true;
            refreshRecordingUi();
            current.stop(text -> {
                if (live != current) return;
                live = null;
                transcribing = false;
                recognitionTone(!text.isEmpty());
                if (text.isEmpty()) refreshRecordingUi();
                else sendRecording(key, draft.trim());
            });
            return;
        }
        var recording = voice.stop();
        var prefs = credentials(app);
        String account = prefs.getString("voiceAccount", "");
        String token = LadAssistantStore.secret(app, "voiceToken");
        String language = voiceLanguage(app).code;
        transcribing = true;
        refreshRecordingUi();
        if (editorDialog != null) editorDialog.dismiss();
        app.refreshAi();
        AppExecutors.NETWORK.execute(() -> {
            String text;
            try { text = LadVoice.transcribe(recording.get(), account, token, language); }
            catch (Exception failure) { text = ""; }
            String transcript = text;
            app.runOnUiThread(() -> {
                if (app.isDestroyed()) return;
                transcribing = false;
                recognitionTone(!transcript.isEmpty());
                if (!transcript.isEmpty()) sendRecording(key, draft.isBlank() ? transcript : draft + "\n" + transcript);
                else {
                    error = "Whisper не зміг розшифрувати запис. Перевір налаштування мікрофона.";
                    app.refreshAi();
                }
            });
        });
    }

    private void sendRecording(String key, String text) {
        if (text.length() > 12_000) {
            setDictationDraft(text);
            app.toast("Розшифровку залишено в полі. Надішли повідомлення частинами.");
            refreshRecordingUi();
        } else send(key, text);
    }

    private void recognitionTone(boolean success) {
        app.quickBeep(success ? ToneGenerator.TONE_PROP_ACK : ToneGenerator.TONE_PROP_NACK);
    }

    private void animateRecording(android.view.View view) {
        var animation = new android.view.animation.AlphaAnimation(.45f, 1f);
        animation.setDuration(600);
        animation.setRepeatMode(android.view.animation.Animation.REVERSE);
        animation.setRepeatCount(android.view.animation.Animation.INFINITE);
        view.startAnimation(animation);
    }

    static boolean quietHours(android.content.SharedPreferences settings, java.time.LocalTime now) {
        int from = settings.getInt("quietFrom", -1);
        int end = settings.getInt("quietUntil", -1);
        int minute = now.getHour() * 60 + now.getMinute();
        if (from < 0 || end < 0 || from == end) return false;
        return from < end ? minute >= from && minute < end : minute >= from || minute < end;
    }

    private boolean send(String key, String message) {
        if (working() || recording() || performingAction || message.isEmpty()) return false;
        ensureLoaded();
        if (message.length() > 12_000) {
            app.toast("Скороти повідомлення до 12 000 символів.");
            return false;
        }
        if (editorDialog != null) editorDialog.dismiss();
        long revision = LadAiContext.revision(app);
        if (revision != contextRevision) {
            historyStart = turns.length();
            contextRevision = revision;
        }
        proposal = null;
        lastManual = "";
        var preferences = credentials(app);
        var relevant = LadAssistant.relevantModules(message);
        String creation = LadAssistant.creationIntent(message);
        if (creation.isEmpty() && !LadAssistant.actionRequested(message) && turns.length() - historyStart >= 2) {
            JSONObject prior = turns.optJSONObject(turns.length() - 1);
            creation = prior.optString("awaitingCreation");
            if (!creation.isEmpty()) relevant.addAll(LadAssistant.relevantModules(text(turns.optJSONObject(turns.length() - 2))));
        }
        final String creationIntent = creation;
        if ("create_event".equals(creationIntent)) relevant.add("calendar");
        if ("create_habit".equals(creationIntent)) relevant.add("habits");
        boolean memory = preferences.getBoolean("assistantMemory", false);
        if (memory && !relevant.contains("memory")) relevant.add("memory");
        JSONObject context = app.geminiContext(relevant);
        if (memory) {
            boolean overview = message.toLowerCase(java.util.Locale.ROOT).contains("що ти про мене");
            LadAssistant.put(context, "memory", LadAssistant.object("items", store().memoryFor(message, overview)));
        }
        var names = new java.util.TreeSet<String>();
        for (var keys = context.keys(); keys.hasNext();) names.add(keys.next());
        // Prior versions could include a memory without an individual grant in a reply.
        String requestScope = revision + (memory ? ":shared-v1:" : ":") + names;
        JSONArray outgoing = new JSONArray();
        int from = Math.max(historyStart, turns.length() - 8);
        int budget = 8_000;
        // Keep the newest complete pairs. Scoped responses never enter unrelated chats.
        int matching = turns.length();
        for (int i = turns.length() - 2; i >= from; i -= 2) {
            JSONObject user = turns.optJSONObject(i);
                JSONObject model = turns.optJSONObject(i + 1);
                if (!requestScope.equals(user.optString("scope"))) break;
                int size = text(user).length() + text(model).length();
                if (size > budget) break;
                budget -= size;
                matching = i;
            }
            for (int i = matching; i < turns.length(); i++) {
                JSONObject item = turns.optJSONObject(i);
                outgoing.put(turn(item.optString("role"), text(item)));
            }
        JSONObject user = turn("user", message);
        LadAssistant.put(user, "scope", requestScope);
        turns.put(user);
        sending = true;
        error = "";
        draft = "";
        java.time.ZonedDateTime now = java.time.ZonedDateTime.now();
        JSONObject factual = LadAssistant.object("local_time", now.toOffsetDateTime().toString(),
            "time_zone", now.getZone().getId(), "weekday", now.getDayOfWeek().name(), "selected_context", context);
        String saved = instructions(app);
        String custom = saved.equals(defaultInstructions(app)) ? "" : saved;
        String system = LadAssistant.prompt(custom, names, preferences.getInt("assistantStyle", 0),
            preferences.getInt("assistantDetail", 1), preferences.getInt("assistantPlanning", 1));
        boolean requested = !creationIntent.isEmpty() || LadAssistant.actionRequested(message);
        boolean actions = (requested || memory) && preferences.getBoolean("assistantActions", false);
        String targetCalendarId = app.suggestionCalendar();
        String allowedCreation = "create_event".equals(creationIntent) && targetCalendarId.isEmpty() ? "" : creationIntent;
        if (!creationIntent.isEmpty()) {
            if (!actions) system += "\nДля створення запису поясни, як увімкнути «Пропонувати дії в Ладі» в налаштуваннях ШІ.";
            else if (allowedCreation.isEmpty()) system += "\nGoogle Календар не підключений. Скажи, що його потрібно підключити для створення події.";
            else system += "\nЯкщо поточне повідомлення просить створити запис або уточнює його поля, виклич " + allowedCreation
                + ". Для події уточни відсутні дату або час початку. Якщо тривалість не вказана, запропонуй одну годину. "
                + "Для звички за замовчуванням використовуй початок сьогодні і повторення щодня. "
                + "Дату та час подавай як YYYY-MM-DD і HH:mm. Якщо виклик інструмента недоступний, "
                + "поверни лише JSON {\"name\":\"" + allowedCreation + "\",\"args\":{...}}. "
                + "Поля звички: title, date, frequency (daily або weekdays), notes. "
                + "Поля події: title, date, start, end та необов’язковий description.";
        }
        // Глобальна інструкція активного часу — понад налаштування «ШІ» і дані (події, звички, рутини, завдання).
        system = system + "\nАктивний час користувача: " + LadSettings.dayStart(app.prefs()) + "–"
            + LadSettings.dayEnd(app.prefs())
            + ". Плануй справи, події та фокус-сесії лише в межах активного часу; "
            + "події календаря, звички, рутини й завдання з наданих даних оцінюй відносно цього проміжку.";
        JSONArray requestParts = new JSONArray();
        if (context.length() > 0 || !creationIntent.isEmpty()) requestParts.put(LadAssistant.object("text", "Дані «Ладу» (JSON):\n" + factual));
        requestParts.put(LadAssistant.object("text", message));
        outgoing.put(LadAssistant.object("role", "user", "parts", requestParts));
        JSONObject payload = LadAssistant.object("contents", outgoing, "systemInstruction",
            LadAssistant.object("parts", new JSONArray().put(LadAssistant.object("text", system))),
            "generationConfig", LadAssistant.object("maxOutputTokens", 2048));
        String targetList = app.assistantTaskList();
        String targetListId = app.assistantTaskListId();
        final LadAssistant.Provider requestProvider = newProvider(app, key);
        provider = requestProvider;
        app.refreshAi();
        generation = AppExecutors.NETWORK.submit(() -> {
            LadAssistant.Result reply = null;
            String failure = "";
            try {
                reply = new LadAssistant(context, actions, memory, !requested, allowedCreation).run((request, initial) -> {
                    if (revision != LadAiContext.revision(app)) throw new InterruptedException();
                    return requestProvider.generate(request, initial);
                }, payload);
            } catch (Exception problem) {
                failure = problem instanceof LadGeminiProvider.GeminiError || problem instanceof LadNvidiaProvider.NvidiaError
                    ? problem.getMessage() : "Не вдалося завершити запит ШІ.";
            }
            LadAssistant.Result received = reply;
            String problem = failure;
            new Handler(Looper.getMainLooper()).post(() -> {
                if (provider != requestProvider || app.isDestroyed()) return;
                provider = null;
                generation = null;
                sending = false;
                if (revision != LadAiContext.revision(app)) {
                    turns.remove(turns.length() - 1);
                    draft = message;
                    error = "Дозволи змінилися. Запит завершено без показу відповіді.";
                } else if (received != null) {
                    String answer = received.text().isEmpty() ? "Підготував пропозицію для підтвердження." : received.text();
                    JSONObject model = turn("model", answer);
                    if (received.proposal() == null && actions && !allowedCreation.isEmpty()) {
                        LadData.put(model, "awaitingCreation", allowedCreation);
                    }
                    turns.put(model);
                    preferences.edit().putLong("assistantTokens",
                        preferences.getLong("assistantTokens", 0) + received.tokens()).apply();
                    proposal = received.proposal();
                    proposalList = targetList;
                    proposalRevision = revision;
                    proposalListId = targetListId;
                    proposalCalendarId = targetCalendarId;
                    if (proposal == null) lastManual = message;
                    saveHistory();
                    if (app.showingAiChat() && app.speech.autoReplies()) {
                        app.speech.speak(LadMarkdown.render(answer));
                    }
                } else {
                    turns.remove(turns.length() - 1);
                    draft = message;
                    error = problem;
                }
                app.refreshAi();
            });
        });
        return true;
    }

    private static String text(JSONObject turn) {
        return turn.optJSONArray("parts").optJSONObject(0).optString("text");
    }

    private void cancelGeneration() {
        if (provider == null || !sending) return;
        JSONObject user = turns.optJSONObject(turns.length() - 1);
        provider.cancel();
        if (generation != null) generation.cancel(true);
        provider = null;
        generation = null;
        sending = false;
        if (user != null) draft = text(user);
        turns.remove(turns.length() - 1);
        error = "Генерацію скасовано.";
        app.refreshAi();
    }

    private void showProposal(LinearLayout body) {
        LadAssistant.Proposal action = proposal;
        LinearLayout panel = app.card(body, "Запропонована дія");
        JSONObject args = action.args();
        String summary = switch (action.name()) {
            case "create_task" -> "Додати справу";
            case "reschedule_task" -> "Перенести справу";
            case "complete_task" -> "Позначити справу виконаною";
            case "reopen_task" -> "Повернути справу до невиконаних";
            case "delete_task" -> "Видалити справу з Google Tasks";
            case "set_task_priority" -> "Змінити пріоритет · " + switch (args.optString("priority")) {
                case "high" -> "високий";
                case "medium" -> "середній";
                default -> "звичайний";
            };
            case "start_focus_session" -> "Запустити фокус на " + args.optInt("minutes") + " хв";
            case "open_screen" -> "Відкрити екран · " + switch (args.optString("screen")) {
                case "today" -> "Сьогодні";
                case "habits" -> "Звички";
                case "tasks" -> "Завдання";
                case "focus" -> "Фокус";
                case "settings" -> "Налаштування";
                case "calendar" -> "Календар";
                default -> "Щоденник";
            };
            case "create_event" -> "Додати подію · " + args.optString("start") + "–" + args.optString("end");
            case "create_habit" -> "Додати звичку · " + ("weekdays".equals(args.optString("frequency")) ? "у будні" : "щодня");
            case "create_journal_entry" -> "Створити запис щоденника";
            case "complete_habit" -> "Відмітити звичку як виконану сьогодні";
            case "archive_habit" -> "Архівувати звичку";
            case "save_user_memory" -> "Запам’ятати · " + args.optString("category");
            default -> "Видалити запис із пам’яті";
        };
        if (args.has("title")) summary += "\n" + args.optString("title");
        if (action.name().endsWith("_task") || action.name().equals("set_task_priority")) summary += "\nСписок: " + proposalList;
        if (args.has("date")) summary += " · " + args.optString("date");
        if (args.has("text")) summary += "\n" + args.optString("text");
        if (args.has("notes")) summary += "\n" + args.optString("notes");
        if (args.has("description")) summary += "\n" + args.optString("description");
        panel.addView(app.label(summary, 15, app.INK, false));
        LinearLayout buttons = app.row();
        buttons.addView(app.action("Відхилити", () -> {
            if (proposal == action) {
                proposal = null;
                actionResult("Дію відхилено.");
            }
        }), new LinearLayout.LayoutParams(0, -2, 1));
        buttons.addView(app.primary("Підтвердити", () -> confirmProposal(action)),
            new LinearLayout.LayoutParams(0, -2, 1));
        panel.addView(buttons);
    }

    private void confirmProposal(LadAssistant.Proposal action) {
        if (proposal != action || !app.assistantVisible()) return;
        proposal = null;
        var settings = credentials(app);
        if (proposalRevision != LadAiContext.revision(app) || !settings.getBoolean("assistantActions", false)
            || action.name().equals("create_event") && !proposalCalendarId.equals(app.suggestionCalendar())
            || (action.name().endsWith("_task") || action.name().equals("set_task_priority")) && !proposalListId.equals(app.assistantTaskListId())) {
            actionResult("Дозволи або список змінилися. Дію не виконано.");
            return;
        }
        JSONObject args = action.args();
        if (action.name().equals("save_user_memory") || action.name().equals("forget_user_memory")) {
            if (!settings.getBoolean("assistantMemory", false)) {
                actionResult("Пам’ять вимкнена.");
                return;
            }
            boolean saved;
            if (action.name().equals("save_user_memory")) {
                saved = store().changeMemory("", args.optString("category"), args.optString("text"), "chat");
            } else {
                String id = "";
                JSONArray records = store().array("memory");
                for (int i = 0; i < records.length(); i++) {
                    JSONObject record = records.optJSONObject(i);
                    if (record != null && Boolean.TRUE.equals(record.opt("shared")) &&
                        args.optString("text").equalsIgnoreCase(record.optString("text"))) id = record.optString("id");
                }
                saved = !id.isEmpty() && store().changeMemory(id, "", "", "chat");
            }
            if (saved) LadAiContext.invalidate(app);
            actionResult(saved ? "Пам’ять оновлено." : "Не вдалося змінити пам’ять. Перевір записи в налаштуваннях.");
        } else {
            performingAction = true;
            app.refreshAi();
            app.assistantExecute(action, this::actionResult);
        }
    }

    private void actionResult(String result) {
        performingAction = false;
        JSONObject previous = turns.optJSONObject(turns.length() - 1);
        if (previous != null && previous.optString("role").equals("model")) {
            JSONObject part = previous.optJSONArray("parts").optJSONObject(0);
            LadAssistant.put(part, "text", text(previous) + "\n\n**Результат у «Ладі»** · " + result);
            saveHistory();
        }
        app.toast(result);
        app.refreshAi();
    }

    private static JSONObject turn(String role, String text) {
        return LadAssistant.object("role", role, "parts", new JSONArray().put(LadAssistant.object("text", text)));
    }

}
