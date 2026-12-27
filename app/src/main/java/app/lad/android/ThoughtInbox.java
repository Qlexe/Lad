package app.lad.android;

import android.view.View;
import android.widget.*;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import java.time.*;
import java.util.*;
import org.json.*;

/** Separate from chat history. Only the text in the consent dialog is used for analysis. */
final class ThoughtInbox {
    private final MainActivity app;
    private final LadAssistantStore store;
    private final List<Row> drafts = new ArrayList<>();
    private LadAssistant.Provider request;
    private int generation;
    private boolean saving;
    private String source = "";

    private static final class Row {
        Thought item;
        boolean selected;
        String error = "";
        Row(Thought item) { this.item = item; }
    }

    ThoughtInbox(MainActivity app, LadAssistantStore store) {
        this.app = app;
        this.store = store;
    }

    void cancel() {
        generation++;
        if (request != null) request.cancel();
        request = null;
    }

    void open() {
        if (saving) { app.toast("Триває збереження…"); return; }
        if (!drafts.isEmpty()) { preview(); return; }
        LinearLayout body = app.column();
        LadForm form = new LadForm(app, "Вивантаження думок", body);
        EditText input = LadForm.field(app, body, "", "Напиши або продиктуй усе, що на думці…", source, true);
        input.setMinLines(4);
        input.setMaxLines(10);
        JournalMic mic = new JournalMic(app, app.ai, body, input, true);
        app.journalMic = mic;
        body.addView(app.label("Локальний розбір розділяє рядки й крапки з комою. ШІ розбирає довільний текст після твого дозволу.", 14, app.MUTED, false));
        Button local = app.action("Розібрати локально", () -> {});
        body.addView(local);
        Button shelf = app.action("Ідеї, цілі й нагадування", () -> {
            if (mic.active()) { app.toast("Спочатку заверши диктування."); return; }
            source = input.getText().toString();
            form.dismiss();
            shelf();
        });
        body.addView(shelf);
        Button memory = app.action("Персональна пам’ять", () -> {
            if (mic.active()) { app.toast("Спочатку заверши диктування."); return; }
            source = input.getText().toString();
            form.dismiss();
            LadAssistantSettings.memory(app);
        });
        body.addView(memory);
        form.secondary.setText("Закрити");
        form.primary.setText("Розібрати з ШІ");
        form.onDismiss(() -> {
            if (app.journalMic == mic) app.journalMic = null;
            mic.close();
            cancel();
        });
        View.OnClickListener analyze = button -> {
            if (mic.active()) { app.toast("Спочатку заверши диктування."); return; }
            String text = input.getText().toString().trim();
            if (text.isEmpty() || text.length() > Thought.INPUT) {
                input.setError("Введи від 1 до 6000 символів.");
                return;
            }
            boolean remote = button == form.primary;
            Runnable run = () -> {
                if (!app.assistantReady() || app.journalMic != mic) return;
                int id = ++generation;
                for (View control : new View[]{input,local,memory,shelf,form.primary}) control.setEnabled(false);
                mic.close();
                form.primary.setText("Розбираю…");
                LadAssistant.Provider provider = remote ? LadAi.newProvider(app, LadAssistantStore.secret(app,"key")) : null;
                request = provider;
                (remote ? AppExecutors.NETWORK : AppExecutors.CPU).execute(() -> {
                    List<Thought> parsed;
                    try {
                        ZonedDateTime at = ZonedDateTime.now();
                        parsed = provider == null ? Thought.local(text) : Thought.parse(
                            LadReview.text(provider.generate(Thought.payload(text,at),true)),at.toLocalDate());
                    } catch (Exception invalid) { parsed = null; }
                    List<Thought> items = parsed;
                    app.runOnUiThread(() -> {
                        if (generation != id || app.isDestroyed() || app.isFinishing()) return;
                        request = null;
                        source = text;
                        form.dismiss();
                        if (items == null) {
                            app.toast(remote ? "Не вдалося розібрати відповідь. Спробуй локально." : "Спробуй до 20 окремих думок за раз.");
                            if (app.assistantReady()) open();
                            return;
                        }
                        for (Thought item : items) drafts.add(new Row(item));
                        if (app.assistantReady()) preview();
                    });
                });
            };
            if (!remote) run.run();
            else if (!LadAi.aiConfigured(app)) app.toast("Налаштуй ШІ або вибери локальний розбір.");
            else {
                var consent = new MaterialAlertDialogBuilder(app).setTitle("Надіслати до " + LadAi.providerName(app) + "?")
                    .setMessage("Провайдер отримає цей текст і місцевий час. Якщо тут є чутлива інформація або нотатки щоденника, обери локальний розбір або окремо дозволь передавання.\n\n" + text)
                    .setNegativeButton("Назад", null).setPositiveButton("Дозволяю надіслати", (d, i) -> run.run()).create();
                LadForm.protect(app, consent);
                consent.show();
            }
        };
        local.setOnClickListener(analyze);
        form.primary.setOnClickListener(analyze);
        form.showPrivate();
    }

    void shelf() {
        JSONArray entries = ThoughtReminder.read(store);
        if (entries == null) { app.toast("Сховище зараз недоступне."); return; }
        LinearLayout body = app.column();
        LadForm form = new LadForm(app, "Ідеї, цілі й нагадування", body);
        form.primary.setVisibility(View.GONE);
        form.secondary.setText("Закрити");
        Button goals = app.action("Система цілей ›", () -> {
            form.dismiss();
            GoalUi.open(app);
        });
        goals.setBackground(app.shape(app.SOFT, 14));
        body.addView(goals);
        app.space(body, 6);
        body.addView(app.label("Зберігаються тільки на цьому пристрої. Торкнися запису, щоб змінити або видалити.", 14, app.MUTED, false));
        if (entries.length() == 0) body.addView(app.label("Записів поки немає.", 16, app.INK, false));
        for (int i = entries.length() - 1; i >= 0; i--) {
            JSONObject row = entries.optJSONObject(i);
            if (row == null) continue;
            Thought item;
            try { item = Thought.decode(row, LocalDate.now()); }
            catch (RuntimeException invalid) { continue; }
            String id = row.optString("id");
            if (!item.kind().privateList() || id.isEmpty()) continue;
            Button entry = app.action(item.summary() + "\n" + item.title(), () -> {
                form.dismiss();
                ThoughtEditor.show(app, item, value -> change(id, value), this::shelf, () -> change(id, null));
            });
            entry.setGravity(android.view.Gravity.START | android.view.Gravity.CENTER_VERTICAL);
            body.addView(entry);
        }
        form.showPrivate();
    }

    private void change(String id, Thought item) {
        if (!ThoughtReminder.change(app,store,id,item,false)) app.toast("Не вдалося змінити запис.");
        shelf();
    }

    static boolean notifications(MainActivity app) {
        if (ThoughtReminder.enabled(app)) return true;
        if (android.os.Build.VERSION.SDK_INT >= 33 && app.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            app.requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 110);
        }
        app.toast("Дозволь сповіщення для нагадувань і повтори збереження.");
        return false;
    }

    private void preview() {
        LinearLayout body = app.column();
        LadForm form = new LadForm(app, "Перевір думки", body);
        body.addView(app.label("Познач потрібні записи. Завдання й події буде надіслано до вибраних сервісів Google. Нагадування можуть надійти із затримкою через енергозбереження.", 14, app.MUTED, false));
        Runnable count = () -> form.primary.setText("Зберегти · " + drafts.stream().filter(row -> row.selected).count());
        for (Row row : drafts) {
            app.space(body, 10);
            Thought item = row.item;
            CheckBox box = new CheckBox(app);
            LadForm.styleCheck(app, box);
            box.setText(item.title());
            box.setTextColor(app.INK);
            box.setMinHeight(app.dp(48));
            box.setChecked(row.selected);
            box.setOnCheckedChangeListener((b, value) -> { row.selected = value; count.run(); });
            body.addView(box);
            String summary = item.summary();
            if (item.kind() == Thought.Kind.TASK) summary += " · " + app.assistantTaskList();
            body.addView(app.label(summary, 14, app.GREEN, true));
            if (!item.details().isEmpty()) body.addView(app.label(item.details(), 14, app.INK, false));
            String issue = row.error.isEmpty() ? item.validation(LocalDateTime.now()) : row.error;
            if (!issue.isEmpty()) body.addView(app.label(issue, 14, app.INK, true));
            body.addView(app.action("Редагувати", () -> {
                form.dismiss();
                ThoughtEditor.show(app, item, edited -> {
                    row.item = edited;
                    row.error = "";
                    preview();
                }, this::preview, null);
            }));
        }
        count.run();
        form.tertiary.setVisibility(View.VISIBLE);
        form.tertiary.setText("Відкинути чернетки");
        form.tertiary.setOnClickListener(v -> new MaterialAlertDialogBuilder(app).setTitle("Відкинути незбережені записи?")
            .setNegativeButton("Назад", null).setPositiveButton("Відкинути", (d,i) -> {
                drafts.clear();
                form.dismiss();
                open();
            }).show());
        form.secondary.setText("Закрити");
        body.addView(app.label("Незбережені чернетки доступні у «Думках» до закриття застосунку.", 13, app.MUTED, false));
        form.primary.setOnClickListener(v -> {
            if (saving) return;
            Deque<Row> queue = new ArrayDeque<>();
            boolean journal = false;
            for (Row row : drafts) {
                if (!row.selected) continue;
                String issue = row.item.validation(LocalDateTime.now());
                if (!issue.isEmpty()) { app.toast(row.item.title() + " · " + issue); return; }
                if (row.item.kind() == Thought.Kind.REMINDER && !notifications(app)) return;
                if (row.item.kind() == Thought.Kind.JOURNAL) journal = true;
                queue.addLast(row);
            }
            if (queue.isEmpty()) { app.toast("Познач записи для збереження."); return; }
            Runnable save = () -> {
                if (saving || !app.assistantReady()) return;
                saving = true;
                form.dismiss();
                source = "";
                new Batch(queue).next();
            };
            if (journal && app.diary.locked()) app.diary.access(save);
            else save.run();
        });
        form.showPrivate();
    }

    /** Serialize callbacks so Google writes never race or repeat already successful rows. */
    private final class Batch {
        final Deque<Row> pending;
        final String list = app.suggestionTaskList(), calendar = app.suggestionCalendar();
        int saved;
        boolean refresh;

        Batch(Deque<Row> pending) { this.pending = pending; }

        void next() {
            if (app.isDestroyed() || app.isFinishing()) return;
            if (pending.isEmpty() || !app.assistantReady()) {
                saving = false;
                if (refresh) app.refreshThoughtCalendar();
                if (app.assistantReady()) {
                    app.toast("Збережено записів: " + saved);
                    if (!drafts.isEmpty()) preview();
                }
                return;
            }
            Row row = pending.removeFirst();
            Thought item = row.item;
            row.error = item.validation(LocalDateTime.now());
            if (!row.error.isEmpty()) { done(row, false, row.error); return; }
            try {
                switch (item.kind()) {
                    case IDEA, GOAL, REMINDER -> {
                        boolean ok = ThoughtReminder.change(app, store, UUID.randomUUID().toString(), item, true);
                        done(row, ok, "Не вдалося зберегти. Перевір дозволи й місце у списку (до 200 записів).");
                    }
                    case JOURNAL -> {
                        if (app.diary.locked()) { done(row,false,"Щоденник заблоковано."); return; }
                        JSONObject note = JournalStore.entry(item.date());
                        LadData.put(note,"title",item.title());
                        LadData.put(note,"text",item.details().isEmpty() ? item.title() : item.details());
                        LadData.put(note,"exclude",true);
                        app.diary.store.put(note,"entry");
                        done(row,true,"");
                    }
                    case TASK, EVENT, HABIT -> {
                        if (item.kind() == Thought.Kind.TASK && (list.isEmpty() || !list.equals(app.suggestionTaskList()))) {
                            done(row,false,"Перевір підключення та вибраний список Google Tasks.");
                            return;
                        }
                        if (item.kind() == Thought.Kind.EVENT && (calendar.isEmpty() || !calendar.equals(app.suggestionCalendar()))) {
                            done(row,false,"Перевір підключення та вибраний календар Google.");
                            return;
                        }
                        boolean[] ok = {false};
                        app.createAiSuggestion(item.suggestion(), () -> ok[0] = true, status -> {
                            if (ok[0] && item.kind() == Thought.Kind.EVENT) refresh = true;
                            done(row, ok[0], status);
                        }, false);
                    }
                }
            } catch (RuntimeException failure) {
                done(row,false,"Не вдалося підтвердити запис. Перед повтором перевір його наявність.");
            }
        }

        void done(Row row, boolean success, String status) {
            if (success) { drafts.remove(row); saved++; }
            else { row.error = status; row.selected = false; }
            app.handler.post(this::next);
        }
    }
}
