package app.lad.android;

import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;
import org.json.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** UI for Stage 5 long-term goals: hierarchy, live linked progress, AI decomposition, and Today view. */
final class GoalUi {
    private static final AppExecutors.Serial TODAY_IO = new AppExecutors.Serial(AppExecutors.IO);
    private static final java.util.concurrent.atomic.AtomicInteger TODAY_GEN = new java.util.concurrent.atomic.AtomicInteger();
    private GoalUi() {}

    static void todaySection(MainActivity app, LinearLayout parent, LocalDate day) {
        if (!day.equals(LocalDate.now())) return;
        LinearLayout container = app.column();
        parent.addView(container);
        GoalStore store = new GoalStore(app);
        int ticket = TODAY_GEN.incrementAndGet();
        java.util.concurrent.atomic.AtomicReference<List<GoalModel.Goal>> stateActive =
            new java.util.concurrent.atomic.AtomicReference<>(List.of());
        java.util.concurrent.atomic.AtomicReference<List<GoalModel.Item>> stateAll =
            new java.util.concurrent.atomic.AtomicReference<>(List.of());
        Runnable[] draw = {null};
        Runnable reload = () -> TODAY_IO.execute(() -> {
            List<GoalModel.Goal> active = store.list(false);
            List<GoalModel.Item> all = active.isEmpty() ? List.of() : store.allItems();
            app.handler.post(() -> {
                if (ticket != TODAY_GEN.get() || app.isDestroyed() || app.isFinishing() || !container.isAttachedToWindow()) return;
                stateActive.set(active);
                stateAll.set(all);
                draw[0].run();
            });
        });
        draw[0] = () -> {
            container.removeAllViews();
            List<GoalModel.Goal> active = stateActive.get();
            if (active.isEmpty()) {
                Button open = app.action("Система цілей ›", () -> open(app));
                open.setBackground(app.shape(app.WHITE, 18));
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, app.dp(48));
                params.topMargin = app.dp(10);
                container.addView(open, params);
                return;
            }
            List<GoalModel.Item> all = stateAll.get();
            Map<String, List<GoalModel.Item>> byGoal = groupByGoal(all);
            LinearLayout card = app.card(container, "Цілі");
            LocalDate today = LocalDate.now();
            int shown = Math.min(3, active.size());
            for (int i = 0; i < shown; i++) {
                GoalModel.Goal goal = active.get(i);
                List<GoalModel.Item> gItems = byGoal.getOrDefault(goal.id(), List.of());
                Map<String, GoalModel.LinkState> states = resolveStates(app, goal, gItems, today);
                GoalModel.Progress p = GoalModel.goalProgress(gItems, states, today);
                LinearLayout row = app.row();
                row.setPadding(0, app.dp(4), 0, app.dp(2));
                TextView title = app.label(goal.title(), 15, app.INK, true);
                title.setMaxLines(1);
                title.setEllipsize(TextUtils.TruncateAt.END);
                row.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
                row.addView(app.label(p.total() > 0 ? p.percent() + "%" : "—", 14, app.GREEN, true));
                row.setOnClickListener(v -> openGoal(app, goal.id()));
                card.addView(row);
                bar(app, card, p.percent());
                String due = GoalModel.dueLabel(goal.due(), today, p.complete());
                StringBuilder meta = new StringBuilder();
                if (!goal.category().isEmpty()) meta.append(goal.category());
                if (!due.isEmpty()) {
                    if (meta.length() > 0) meta.append(" · ");
                    meta.append(due);
                }
                if (meta.length() > 0) card.addView(app.label(meta.toString(), 12, app.MUTED, false));
                app.space(card, 6);
            }
            List<GoalModel.Item> actions = GoalModel.todayActions(active, all, today);
            if (!actions.isEmpty()) {
                card.addView(app.label("Дії на сьогодні", 14, app.MUTED, true));
                Map<String, GoalModel.Goal> goalMap = new HashMap<>();
                for (GoalModel.Goal g : active) goalMap.put(g.id(), g);
                for (GoalModel.Item action : actions) {
                    boolean done = action.isDone(today);
                    LinearLayout row = app.row();
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    CheckBox box = new CheckBox(app);
                    LadForm.styleCheck(app, box);
                    box.setText(action.title());
                    box.setTextSize(15);
                    box.setTextColor(done ? app.MUTED : app.INK);
                    box.setChecked(done);
                    box.setOnClickListener(v -> {
                        boolean checked = box.isChecked();
                        GoalModel.Item updated = new GoalModel.Item(
                            action.id(), action.goalId(), action.parentId(), action.kind(), action.title(),
                            action.ref(), action.due(), action.position(), action.daily(),
                            !action.daily() && checked, action.daily() && checked ? today : null, action.created());
                        List<GoalModel.Item> nextAll = new ArrayList<>(stateAll.get());
                        for (int idx = 0; idx < nextAll.size(); idx++) {
                            if (nextAll.get(idx).id().equals(action.id())) { nextAll.set(idx, updated); break; }
                        }
                        stateAll.set(nextAll);
                        draw[0].run();
                        TODAY_IO.execute(() -> store.toggleDone(action, checked, today));
                    });
                    row.addView(box, new LinearLayout.LayoutParams(0, -2, 1));
                    Button more = app.action("⋯", () -> {
                        GoalModel.Goal g = goalMap.get(action.goalId());
                        actionMenu(app, store, g, action, today, reload);
                    });
                    more.setContentDescription("Дії для " + action.title());
                    row.addView(more, new LinearLayout.LayoutParams(app.dp(42), app.dp(42)));
                    card.addView(row);
                }
            }
            Button allBtn = app.action(active.size() > 3 ? "Усі цілі (" + active.size() + ") ›" : "Відкрити цілі ›",
                () -> open(app));
            allBtn.setBackground(app.shape(app.SOFT, 14));
            app.space(card, 6);
            card.addView(allBtn);
        };
        TODAY_IO.execute(() -> {
            List<GoalModel.Goal> active = store.list(false);
            List<GoalModel.Item> all = active.isEmpty() ? List.of() : store.allItems();
            app.handler.post(() -> {
                if (ticket != TODAY_GEN.get() || app.isDestroyed() || app.isFinishing()) return;
                stateActive.set(active);
                stateAll.set(all);
                draw[0].run();
            });
        });
    }

    static void open(MainActivity app) { open(app, false, ""); }

    static void open(MainActivity app, boolean archived) { open(app, archived, ""); }

    static void open(MainActivity app, boolean archived, String categoryFilter) {
        GoalStore store = new GoalStore(app);
        LinearLayout body = app.column();
        LadForm form = new LadForm(app, "Система цілей", body);
        LinearLayout tabs = app.diary.strip(body);
        app.diary.chip(tabs, "Активні", !archived, () -> { form.dismiss(); open(app, false, categoryFilter); });
        app.diary.chip(tabs, "Архів", archived, () -> { form.dismiss(); open(app, true, categoryFilter); });
        List<GoalModel.Goal> rawGoals = store.list(archived);
        TreeSet<String> usedCategories = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (GoalModel.Goal g : rawGoals) if (!g.category().isEmpty()) usedCategories.add(g.category());
        if (!usedCategories.isEmpty() || !categoryFilter.isEmpty()) {
            Button filter = app.action(categoryFilter.isEmpty() ? "Усі категорії ▾" : categoryFilter + " ▾", () -> {
                List<String> choices = new ArrayList<>();
                choices.add("Усі категорії");
                choices.addAll(usedCategories);
                new MaterialAlertDialogBuilder(app).setTitle("Фільтр за категорією")
                    .setItems(choices.toArray(new String[0]), (d, which) -> {
                        form.dismiss();
                        open(app, archived, which == 0 ? "" : choices.get(which));
                    }).show();
            });
            body.addView(filter);
        }
        List<Thought> shelfGoals = shelfGoals(app);
        if (!archived && !shelfGoals.isEmpty()) {
            Button imp = app.action("Імпортувати з думок (" + shelfGoals.size() + ")", () -> {
                form.dismiss();
                importFromShelf(app, shelfGoals);
            });
            imp.setBackground(app.shape(app.SOFT, 14));
            body.addView(imp);
            app.space(body, 6);
        }
        List<GoalModel.Goal> goals = GoalModel.filterByCategory(rawGoals, categoryFilter);
        if (goals.isEmpty()) {
            body.addView(app.label(archived ? "В архіві поки немає цілей."
                : "Додай довгострокову ціль, розбий її на етапи та прив’яжи завдання, звички або щоденні дії.",
                15, app.MUTED, false));
        } else {
            List<GoalModel.Item> all = store.allItems();
            Map<String, List<GoalModel.Item>> byGoal = groupByGoal(all);
            LocalDate today = LocalDate.now();
            for (GoalModel.Goal goal : goals) {
                List<GoalModel.Item> items = byGoal.getOrDefault(goal.id(), List.of());
                Map<String, GoalModel.LinkState> states = resolveStates(app, goal, items, today);
                GoalModel.Progress p = GoalModel.goalProgress(items, states, today);
                long stages = items.stream().filter(i -> i.kind() == GoalModel.Kind.STAGE).count();
                LinearLayout card = app.column();
                card.setPadding(app.dp(12), app.dp(10), app.dp(12), app.dp(10));
                card.setBackground(app.shape(app.PAPER, 16));
                card.setOnClickListener(v -> { form.dismiss(); openGoal(app, goal.id()); });
                LinearLayout head = app.row();
                TextView title = app.label(goal.title(), 16, app.INK, true);
                title.setMaxLines(2);
                title.setEllipsize(TextUtils.TruncateAt.END);
                head.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
                head.addView(app.label(p.total() > 0 ? p.percent() + "%" : "—", 15, app.GREEN, true));
                card.addView(head);
                app.space(card, 4);
                bar(app, card, p.percent());
                StringBuilder meta = new StringBuilder();
                if (!goal.category().isEmpty()) meta.append(goal.category()).append(" · ");
                if (stages > 0) meta.append("Етапів: ").append(stages).append(" · ");
                meta.append(p.summary());
                String due = GoalModel.dueLabel(goal.due(), today, p.complete());
                if (!due.isEmpty()) meta.append(" · ").append(due);
                if (goal.priority() == 2) meta.append(" · Високий пріоритет");
                card.addView(app.label(meta.toString(), 13, app.MUTED, false));
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
                params.bottomMargin = app.dp(8);
                body.addView(card, params);
            }
        }
        form.secondary.setText("Закрити");
        if (!archived) {
            form.primary.setText("Нова ціль");
            form.primary.setOnClickListener(v -> { form.dismiss(); editGoal(app, null, null); });
        } else {
            form.primary.setVisibility(View.GONE);
        }
        form.onDismiss(() -> { if (app.assistantReady()) app.finishDayPlan(); });
        form.showPrivate();
    }

    static void editGoal(MainActivity app, GoalModel.Goal existing, Thought seed) {
        LinearLayout body = app.column();
        String initTitle = existing != null ? existing.title() : seed != null ? seed.title() : "";
        String initDetails = existing != null ? existing.details() : seed != null ? seed.details() : "";
        String[] category = {existing != null ? existing.category() : ""};
        int initPriority = existing != null ? existing.priority() : 1;
        LocalDate[] due = {existing != null ? existing.due() : null};
        EditText title = LadForm.field(app, body, "Назва цілі", "Наприклад: вивчити англійську до B2", initTitle, false);
        EditText details = LadForm.field(app, body, "Опис (необов’язково)", "Чому це важливо та який результат потрібен", initDetails, true);
        details.setMaxLines(5);
        Button categoryBtn = app.action(category[0].isEmpty() ? "Категорія: без категорії" : "Категорія: " + category[0], () -> {});
        categoryBtn.setOnClickListener(v -> LadCategories.pick(app, entry -> {
            category[0] = entry.name();
            categoryBtn.setText(category[0].isEmpty() ? "Категорія: без категорії" : "Категорія: " + category[0]);
        }));
        body.addView(categoryBtn);
        Button dueBtn = app.action(due[0] == null ? "Термін: без дати" : "Термін: " + due[0], () -> {});
        Button clearDue = app.action("Прибрати термін", () -> {});
        clearDue.setVisibility(due[0] == null ? View.GONE : View.VISIBLE);
        dueBtn.setOnClickListener(v -> app.pickDate(due[0] == null ? LocalDate.now().plusMonths(1) : due[0], picked -> {
            due[0] = picked;
            dueBtn.setText("Термін: " + picked);
            clearDue.setVisibility(View.VISIBLE);
        }));
        clearDue.setOnClickListener(v -> {
            due[0] = null;
            dueBtn.setText("Термін: без дати");
            clearDue.setVisibility(View.GONE);
        });
        body.addView(dueBtn);
        body.addView(clearDue);
        body.addView(app.label("Пріоритет", 14, app.MUTED, true));
        Spinner priority = new Spinner(app);
        priority.setAdapter(new ArrayAdapter<>(app, android.R.layout.simple_spinner_dropdown_item, GoalModel.PRIORITIES));
        priority.setSelection(Math.max(0, Math.min(2, initPriority)));
        body.addView(priority);
        LadForm form = new LadForm(app, existing == null ? "Нова ціль" : "Редагувати ціль", body);
        form.secondary.setOnClickListener(v -> {
            form.dismiss();
            if (existing != null) openGoal(app, existing.id());
            else open(app, false);
        });
        form.primary.setOnClickListener(v -> {
            String t = title.getText().toString().trim();
            String d = details.getText().toString().trim();
            if (t.isEmpty() || t.length() > GoalModel.TITLE_LIMIT) {
                title.setError("Від 1 до " + GoalModel.TITLE_LIMIT + " символів");
                return;
            }
            if (d.length() > GoalModel.DETAILS_LIMIT) {
                details.setError("До " + GoalModel.DETAILS_LIMIT + " символів");
                return;
            }
            long now = System.currentTimeMillis();
            GoalModel.Goal saved = new GoalModel.Goal(
                existing == null ? UUID.randomUUID().toString() : existing.id(),
                t, d, category[0], due[0], priority.getSelectedItemPosition(),
                existing != null && existing.archived(),
                existing == null ? now : existing.created(), now);
            new GoalStore(app).save(saved);
            form.dismiss();
            openGoal(app, saved.id());
        });
        form.showPrivate();
    }

    static void openGoal(MainActivity app, String goalId) {
        GoalStore store = new GoalStore(app);
        GoalModel.Goal goal = store.get(goalId);
        if (goal == null) { open(app, false); return; }
        LocalDate today = LocalDate.now();
        List<GoalModel.Item> items = store.items(goalId);
        Map<String, GoalModel.LinkState> states = resolveStates(app, goal, items, today);
        GoalModel.Progress progress = GoalModel.goalProgress(items, states, today);
        LinearLayout body = app.column();
        LadForm form = new LadForm(app, goal.title(), body);
        if (!goal.details().isEmpty()) {
            body.addView(app.label(goal.details(), 14, app.MUTED, false));
            app.space(body, 6);
        }
        StringBuilder info = new StringBuilder(GoalModel.PRIORITIES[Math.max(0, Math.min(2, goal.priority()))] + " пріоритет");
        if (!goal.category().isEmpty()) info.append(" · ").append(goal.category());
        String due = GoalModel.dueLabel(goal.due(), today, progress.complete());
        if (!due.isEmpty()) info.append(" · ").append(due);
        if (goal.archived()) info.append(" · В архіві");
        body.addView(app.label(info.toString(), 13, app.MUTED, false));
        app.space(body, 6);
        body.addView(app.label("Прогрес · " + progress.summary(), 15, app.GREEN, true));
        bar(app, body, progress.percent());
        if (progress.missing() > 0) {
            body.addView(app.label("Частина прив’язаних завдань або звичок недоступна (офлайн або видалена). Вони не впливають на відсоток.", 12, app.MUTED, false));
        }
        app.space(body, 8);
        LinearLayout controls = app.row();
        if (!goal.archived()) {
            controls.addView(app.action("Декомпозиція ШІ", () -> {
                form.dismiss();
                decompose(app, goal);
            }), new LinearLayout.LayoutParams(0, -2, 1));
        }
        controls.addView(app.action("Параметри", () -> goalMenu(app, store, goal, form)),
            new LinearLayout.LayoutParams(0, -2, 1));
        body.addView(controls);

        List<GoalModel.Item> stages = new ArrayList<>();
        Set<String> stageIds = new HashSet<>();
        for (GoalModel.Item item : items) {
            if (item.kind() == GoalModel.Kind.STAGE) {
                stages.add(item);
                stageIds.add(item.id());
            }
        }
        for (GoalModel.Item stage : stages) {
            GoalModel.Progress sp = GoalModel.stageProgress(stage, items, states, today);
            LinearLayout card = app.column();
            card.setPadding(app.dp(12), app.dp(10), app.dp(12), app.dp(10));
            card.setBackground(app.shape(app.PAPER, 16));
            LinearLayout head = app.row();
            head.setGravity(Gravity.CENTER_VERTICAL);
            TextView stTitle = app.label(stage.title(), 16, app.INK, true);
            head.addView(stTitle, new LinearLayout.LayoutParams(0, -2, 1));
            head.addView(app.label(sp.percent() + "%", 14, app.GREEN, true));
            Button stMenu = app.action("⋯", () -> {
                List<String> opts = new ArrayList<>();
                boolean empty = items.stream().noneMatch(i -> stage.id().equals(i.parentId()));
                opts.add("Додати крок");
                if (empty) opts.add(stage.done() ? "Позначити незавершеним" : "Позначити завершеним");
                opts.add("Редагувати етап");
                opts.add("Видалити етап");
                new MaterialAlertDialogBuilder(app).setTitle(stage.title())
                    .setItems(opts.toArray(new String[0]), (d, which) -> {
                        String picked = opts.get(which);
                        if (picked.equals("Додати крок")) { form.dismiss(); addStepMenu(app, store, goal, stage.id()); }
                        else if (picked.startsWith("Позначити")) {
                            store.toggleDone(stage, !stage.done(), today);
                            form.dismiss();
                            openGoal(app, goalId);
                        } else if (picked.equals("Редагувати етап")) { form.dismiss(); editStage(app, store, goal, stage); }
                        else confirmDeleteItem(app, store, goal, stage, form);
                    }).show();
            });
            head.addView(stMenu, new LinearLayout.LayoutParams(app.dp(42), app.dp(42)));
            card.addView(head);
            bar(app, card, sp.percent());
            String stDue = GoalModel.dueLabel(stage.due(), today, sp.complete());
            if (!stDue.isEmpty()) card.addView(app.label(stDue, 12, app.MUTED, false));
            boolean hasChildren = false;
            for (GoalModel.Item child : items) {
                if (child.kind() != GoalModel.Kind.STAGE && stage.id().equals(child.parentId())) {
                    hasChildren = true;
                    renderItem(app, store, goal, child, states, today, card, form);
                }
            }
            if (!hasChildren) card.addView(app.label("Етап порожній · додай справу, звичку або дію", 13, app.MUTED, false));
            if (!goal.archived()) {
                card.addView(app.action("+ Крок до етапу", () -> {
                    form.dismiss();
                    addStepMenu(app, store, goal, stage.id());
                }));
            }
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
            params.topMargin = app.dp(10);
            body.addView(card, params);
        }

        List<GoalModel.Item> direct = new ArrayList<>();
        for (GoalModel.Item item : items) {
            if (item.kind() != GoalModel.Kind.STAGE && (item.parentId().isEmpty() || !stageIds.contains(item.parentId()))) {
                direct.add(item);
            }
        }
        if (!direct.isEmpty()) {
            app.space(body, 10);
            body.addView(app.label(stages.isEmpty() ? "Кроки" : "Загальні кроки", 15, app.MUTED, true));
            for (GoalModel.Item item : direct) renderItem(app, store, goal, item, states, today, body, form);
        }

        if (stages.isEmpty() && direct.isEmpty()) {
            app.space(body, 8);
            body.addView(app.label("Додай перший етап, прив’яжи завдання або скористайся ШІ-декомпозицією.", 15, app.MUTED, false));
        }

        if (!goal.archived()) {
            app.space(body, 10);
            LinearLayout addRow = app.row();
            addRow.addView(app.action("+ Етап", () -> { form.dismiss(); editStage(app, store, goal, null); }),
                new LinearLayout.LayoutParams(0, -2, 1));
            addRow.addView(app.action("+ Крок", () -> { form.dismiss(); addStepMenu(app, store, goal, ""); }),
                new LinearLayout.LayoutParams(0, -2, 1));
            body.addView(addRow);
        }

        form.secondary.setText("До списку");
        form.secondary.setOnClickListener(v -> { form.dismiss(); open(app, goal.archived()); });
        form.primary.setText("Закрити");
        form.primary.setOnClickListener(v -> {
            form.dismiss();
            if (app.assistantReady()) app.finishDayPlan();
        });
        form.showPrivate();
    }

    private static void renderItem(MainActivity app, GoalStore store, GoalModel.Goal goal, GoalModel.Item item,
                                   Map<String, GoalModel.LinkState> states, LocalDate today,
                                   LinearLayout container, LadForm form) {
        LinearLayout row = app.row();
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, app.dp(4), 0, app.dp(2));
        if (item.kind() == GoalModel.Kind.TASK) {
            GoalModel.LinkState st = states.getOrDefault(item.ref(), GoalModel.LinkState.missing());
            GoalModel.Ref ref = GoalModel.parseRef(item.ref());
            CheckBox box = new CheckBox(app);
            LadForm.styleCheck(app, box);
            box.setText(item.title());
            box.setTextSize(15);
            box.setEnabled(st.found() && ref != null);
            box.setChecked(st.done());
            box.setTextColor(st.found() ? (st.done() ? app.MUTED : app.INK) : app.MUTED);
            box.setOnClickListener(v -> {
                if (ref == null) return;
                app.toggleTask(ref.list(), ref.id(), box.isChecked());
                app.toast("Оновлюю Google Tasks…");
                form.dismiss();
                openGoal(app, goal.id());
            });
            LinearLayout info = app.column();
            info.addView(box);
            info.addView(app.label("Google Tasks · " + st.label(), 12, app.MUTED, false));
            row.addView(info, new LinearLayout.LayoutParams(0, -2, 1));
            row.addView(unlinkButton(app, "Відв’язати " + item.title(), () -> {
                store.deleteItem(item);
                form.dismiss();
                openGoal(app, goal.id());
            }), new LinearLayout.LayoutParams(app.dp(42), app.dp(42)));
        } else if (item.kind() == GoalModel.Kind.HABIT) {
            GoalModel.LinkState st = states.getOrDefault(item.ref(), GoalModel.LinkState.missing());
            GoalModel.Ref ref = GoalModel.parseRef(item.ref());
            LinearLayout info = app.column();
            info.addView(app.label(item.title(), 15, st.found() ? app.INK : app.MUTED, false));
            info.addView(app.label("Звичка · " + st.label(), 12, app.MUTED, false));
            if (st.found() && ref != null) {
                info.setOnClickListener(v -> {
                    JSONObject habit = findHabit(app, ref.id());
                    if (habit == null) return;
                    form.dismiss();
                    app.habitsUi.progress(habit, today, () -> openGoal(app, goal.id()));
                });
            }
            row.addView(info, new LinearLayout.LayoutParams(0, -2, 1));
            row.addView(unlinkButton(app, "Відв’язати " + item.title(), () -> {
                store.deleteItem(item);
                form.dismiss();
                openGoal(app, goal.id());
            }), new LinearLayout.LayoutParams(app.dp(42), app.dp(42)));
        } else {
            boolean done = item.isDone(today);
            CheckBox box = new CheckBox(app);
            LadForm.styleCheck(app, box);
            box.setText(item.title());
            box.setTextSize(15);
            box.setChecked(done);
            box.setTextColor(done ? app.MUTED : app.INK);
            box.setOnClickListener(v -> {
                store.toggleDone(item, box.isChecked(), today);
                form.dismiss();
                openGoal(app, goal.id());
            });
            LinearLayout info = app.column();
            info.addView(box);
            StringBuilder meta = new StringBuilder(item.daily() ? "Щоденна дія" : "Дія");
            String due = GoalModel.dueLabel(item.due(), today, done);
            if (!due.isEmpty()) meta.append(" · ").append(due);
            info.addView(app.label(meta.toString(), 12, app.MUTED, false));
            row.addView(info, new LinearLayout.LayoutParams(0, -2, 1));
            Button more = app.action("⋯", () -> {
                form.dismiss();
                actionMenu(app, store, goal, item, today, () -> openGoal(app, goal.id()));
            });
            more.setContentDescription("Опції для " + item.title());
            row.addView(more, new LinearLayout.LayoutParams(app.dp(42), app.dp(42)));
        }
        container.addView(row);
    }

    private static Button unlinkButton(MainActivity app, String desc, Runnable action) {
        Button button = app.action("×", action);
        button.setContentDescription(desc);
        return button;
    }

    private static void goalMenu(MainActivity app, GoalStore store, GoalModel.Goal goal, LadForm form) {
        String archiveLabel = goal.archived() ? "Повернути з архіву" : "В архів";
        new MaterialAlertDialogBuilder(app).setTitle(goal.title())
            .setItems(new String[]{"Редагувати", archiveLabel, "Видалити"}, (d, i) -> {
                if (i == 0) { form.dismiss(); editGoal(app, goal, null); }
                else if (i == 1) {
                    store.setArchived(goal.id(), !goal.archived());
                    form.dismiss();
                    openGoal(app, goal.id());
                } else {
                    new MaterialAlertDialogBuilder(app).setTitle("Видалити ціль?")
                        .setMessage("Етапи й дії цілі буде видалено. Завдання Google та звички залишаться.")
                        .setNegativeButton("Скасувати", null)
                        .setPositiveButton("Видалити", (confirm, w) -> {
                            store.delete(goal.id());
                            form.dismiss();
                            open(app, goal.archived());
                        }).show();
                }
            }).show();
    }

    private static void confirmDeleteItem(MainActivity app, GoalStore store, GoalModel.Goal goal,
                                          GoalModel.Item stage, LadForm form) {
        new MaterialAlertDialogBuilder(app).setTitle("Видалити етап?")
            .setMessage("Дії етапу буде видалено. Прив’язані завдання Google та звички залишаться.")
            .setNegativeButton("Скасувати", null)
            .setPositiveButton("Видалити", (c, w) -> {
                store.deleteItem(stage);
                form.dismiss();
                openGoal(app, goal.id());
            }).show();
    }

    private static void editStage(MainActivity app, GoalStore store, GoalModel.Goal goal, GoalModel.Item existing) {
        LinearLayout body = app.column();
        EditText title = LadForm.field(app, body, "Назва етапу", "Наприклад: базовий рівень",
            existing == null ? "" : existing.title(), false);
        LocalDate[] due = {existing == null ? null : existing.due()};
        Button dueBtn = app.action(due[0] == null ? "Термін: без дати" : "Термін: " + due[0], () -> {});
        dueBtn.setOnClickListener(v -> app.pickDate(due[0] == null ? LocalDate.now().plusWeeks(2) : due[0], picked -> {
            due[0] = picked;
            dueBtn.setText("Термін: " + picked);
        }));
        body.addView(dueBtn);
        LadForm form = new LadForm(app, existing == null ? "Новий етап" : "Редагувати етап", body);
        form.secondary.setOnClickListener(v -> { form.dismiss(); openGoal(app, goal.id()); });
        form.primary.setOnClickListener(v -> {
            String t = title.getText().toString().trim();
            if (t.isEmpty() || t.length() > 120) { title.setError("Від 1 до 120 символів"); return; }
            long now = System.currentTimeMillis();
            GoalModel.Item saved = new GoalModel.Item(
                existing == null ? UUID.randomUUID().toString() : existing.id(),
                goal.id(), "", GoalModel.Kind.STAGE, t, "", due[0],
                existing == null ? store.nextPosition(goal.id(), "") : existing.position(),
                false, existing != null && existing.done(), null, existing == null ? now : existing.created());
            store.saveItem(saved);
            form.dismiss();
            openGoal(app, goal.id());
        });
        form.showPrivate();
    }

    private static void addStepMenu(MainActivity app, GoalStore store, GoalModel.Goal goal, String parentId) {
        String[] options = {"Локальна або щоденна дія", "Прив’язати завдання Google", "Прив’язати звичку",
            "Створити завдання Google", "Створити звичку"};
        new MaterialAlertDialogBuilder(app).setTitle("Додати крок")
            .setItems(options, (d, i) -> {
                switch (i) {
                    case 0 -> editAction(app, store, goal, parentId, null, () -> openGoal(app, goal.id()));
                    case 1 -> pickTask(app, store, goal, parentId);
                    case 2 -> pickHabit(app, store, goal, parentId);
                    case 3 -> createTaskStep(app, store, goal, parentId);
                    case 4 -> createHabitStep(app, store, goal, parentId);
                }
            }).setNegativeButton("Скасувати", (d, i) -> openGoal(app, goal.id())).show();
    }

    private static void editAction(MainActivity app, GoalStore store, GoalModel.Goal goal,
                                   String parentId, GoalModel.Item existing, Runnable after) {
        LinearLayout body = app.column();
        EditText title = LadForm.field(app, body, "Назва дії", "Наприклад: 20 хвилин читання",
            existing == null ? "" : existing.title(), false);
        MaterialSwitch daily = new MaterialSwitch(app);
        daily.setText("Щоденна дія");
        daily.setTextColor(app.INK);
        daily.setChecked(existing != null && existing.daily());
        body.addView(daily);
        LocalDate[] due = {existing == null ? null : existing.due()};
        Button dueBtn = app.action(due[0] == null ? "Термін: без дати" : "Термін: " + due[0], () -> {});
        dueBtn.setOnClickListener(v -> app.pickDate(due[0] == null ? LocalDate.now() : due[0], picked -> {
            due[0] = picked;
            dueBtn.setText("Термін: " + picked);
        }));
        body.addView(dueBtn);
        LadForm form = new LadForm(app, existing == null ? "Нова дія" : "Редагувати дію", body);
        form.secondary.setOnClickListener(v -> { form.dismiss(); after.run(); });
        form.primary.setOnClickListener(v -> {
            String t = title.getText().toString().trim();
            if (t.isEmpty() || t.length() > 120) { title.setError("Від 1 до 120 символів"); return; }
            long now = System.currentTimeMillis();
            boolean isDaily = daily.isChecked();
            GoalModel.Item saved = new GoalModel.Item(
                existing == null ? UUID.randomUUID().toString() : existing.id(),
                goal.id(), existing == null ? parentId : existing.parentId(),
                GoalModel.Kind.ACTION, t, "", isDaily ? null : due[0],
                existing == null ? store.nextPosition(goal.id(), parentId) : existing.position(),
                isDaily, existing != null && !isDaily && existing.done(),
                existing != null && isDaily ? existing.doneDate() : null,
                existing == null ? now : existing.created());
            store.saveItem(saved);
            form.dismiss();
            after.run();
        });
        form.showPrivate();
    }

    private static void actionMenu(MainActivity app, GoalStore store, GoalModel.Goal goal,
                                   GoalModel.Item item, LocalDate today, Runnable after) {
        String[] options = {"Додати в план дня", "Запустити фокус", "Редагувати", "Видалити"};
        new MaterialAlertDialogBuilder(app).setTitle(item.title())
            .setItems(options, (d, i) -> {
                switch (i) {
                    case 0 -> addToDayPlan(app, item, today, after);
                    case 1 -> {
                        app.prefs().edit().putString(FocusAlarm.LABEL, item.title()).apply();
                        app.navigate(3);
                    }
                    case 2 -> editAction(app, store, goal, item.parentId(), item, after);
                    case 3 -> {
                        store.deleteItem(item);
                        after.run();
                    }
                }
            }).setNegativeButton("Закрити", null).show();
    }

    private static void addToDayPlan(MainActivity app, GoalModel.Item item, LocalDate today, Runnable after) {
        int duration = 25;
        LadDatabase db = LadDatabase.get(app);
        String existing = db.dayPlan(today.toString());
        JSONArray plan = LadSchedule.planArray(existing);
        int start = LadSchedule.dayMinute(app, true);
        int end = LadSchedule.dayMinute(app, false);
        int nowMin = LocalTime.now().toSecondOfDay() / 60;
        List<PlanRules.Span> busy = new ArrayList<>();
        for (DayScheduleUi.Entry e : app.fixedEntries(today, true)) busy.add(new PlanRules.Span(e.start(), e.end()));
        for (LadSchedule.Block b : LadSchedule.blocks(existing)) busy.add(new PlanRules.Span(b.from(), b.until()));
        List<PlanRules.Span> gaps = PlanRules.gaps(Math.max(start, nowMin), end, busy);
        PlanRules.Span slot = null;
        for (PlanRules.Span g : gaps) {
            if (g.end() - g.start() >= duration) { slot = g; break; }
        }
        if (slot == null) {
            app.toast("Сьогодні немає вільного вікна на 25 хв.");
            LadPlanner.open(app, today, false);
            return;
        }
        int from = slot.start();
        int until = from + duration;
        JSONObject block = LadAssistant.object(
            "id", UUID.randomUUID().toString(),
            "start", PowerSchedule.clock(from),
            "end", PowerSchedule.clock(until),
            "title", item.title(),
            "origin", "new",
            "ai", false,
            "needsPower", false,
            "done", false);
        plan.put(block);
        db.putDayPlan(today.toString(), plan.toString(), System.currentTimeMillis());
        PlanAlerts.checkAsync(app);
        app.finishDayPlan();
        app.toast("Додано у план дня · " + PowerSchedule.clock(from) + "–" + PowerSchedule.clock(until));
        after.run();
    }

    private static void pickTask(MainActivity app, GoalStore store, GoalModel.Goal goal, String parentId) {
        List<String> labels = new ArrayList<>();
        List<GoalModel.Ref> refs = new ArrayList<>();
        List<String> titles = new ArrayList<>();
        for (var entry : app.tasks.entrySet()) {
            String listName = app.taskListName(entry.getKey());
            JSONArray list = entry.getValue();
            for (int i = 0; i < list.length(); i++) {
                JSONObject task = list.optJSONObject(i);
                if (task == null || task.optBoolean("deleted")) continue;
                String id = task.optString("id");
                String title = task.optString("title").trim();
                if (id.isEmpty() || title.isEmpty()) continue;
                String ref = GoalModel.taskRef(entry.getKey(), id);
                if (store.hasRef(goal.id(), ref)) continue;
                String prefix = app.taskDone(entry.getKey(), task) ? "✓ " : "○ ";
                labels.add(prefix + title + (listName.isEmpty() ? "" : "\n" + listName));
                refs.add(new GoalModel.Ref(entry.getKey(), id));
                titles.add(title);
            }
        }
        if (refs.isEmpty()) {
            app.toast("Немає доступних завдань Google для прив’язки.");
            openGoal(app, goal.id());
            return;
        }
        new MaterialAlertDialogBuilder(app).setTitle("Вибери завдання Google")
            .setItems(labels.toArray(new String[0]), (d, i) -> {
                store.saveItem(new GoalModel.Item(
                    UUID.randomUUID().toString(), goal.id(), parentId, GoalModel.Kind.TASK,
                    titles.get(i), refs.get(i).key(), null, store.nextPosition(goal.id(), parentId),
                    false, false, null, System.currentTimeMillis()));
                openGoal(app, goal.id());
            }).setNegativeButton("Скасувати", (d, i) -> openGoal(app, goal.id())).show();
    }

    private static void pickHabit(MainActivity app, GoalStore store, GoalModel.Goal goal, String parentId) {
        JSONArray habits = app.data.optJSONArray("habits");
        List<String> labels = new ArrayList<>();
        List<String> ids = new ArrayList<>();
        List<String> titles = new ArrayList<>();
        for (int i = 0; habits != null && i < habits.length(); i++) {
            JSONObject h = habits.optJSONObject(i);
            if (h == null || h.optBoolean("archived")) continue;
            String id = h.optString("id");
            String name = h.optString("name").trim();
            if (id.isEmpty() || name.isEmpty() || store.hasRef(goal.id(), GoalModel.habitRef(id))) continue;
            labels.add(name);
            ids.add(id);
            titles.add(name);
        }
        if (ids.isEmpty()) {
            app.toast("Немає доступних звичок для прив’язки.");
            openGoal(app, goal.id());
            return;
        }
        new MaterialAlertDialogBuilder(app).setTitle("Вибери звичку")
            .setItems(labels.toArray(new String[0]), (d, i) -> {
                store.saveItem(new GoalModel.Item(
                    UUID.randomUUID().toString(), goal.id(), parentId, GoalModel.Kind.HABIT,
                    titles.get(i), GoalModel.habitRef(ids.get(i)), null, store.nextPosition(goal.id(), parentId),
                    false, false, null, System.currentTimeMillis()));
                openGoal(app, goal.id());
            }).setNegativeButton("Скасувати", (d, i) -> openGoal(app, goal.id())).show();
    }

    private static void createTaskStep(MainActivity app, GoalStore store, GoalModel.Goal goal, String parentId) {
        if (app.suggestionTaskList().isEmpty()) {
            app.toast("Спершу підключи Google Tasks.");
            openGoal(app, goal.id());
            return;
        }
        LinearLayout body = app.column();
        EditText title = LadForm.field(app, body, "Назва завдання", "Створиться у вибраному списку Google Tasks", "", false);
        EditText notes = LadForm.field(app, body, "Нотатка (необов’язково)", "", "", true);
        LocalDate[] due = {LocalDate.now()};
        Button dueBtn = app.action("Термін: " + due[0], () -> {});
        dueBtn.setOnClickListener(v -> app.pickDate(due[0], picked -> { due[0] = picked; dueBtn.setText("Термін: " + picked); }));
        body.addView(dueBtn);
        LadForm form = new LadForm(app, "Нове завдання для цілі", body);
        form.secondary.setOnClickListener(v -> { form.dismiss(); openGoal(app, goal.id()); });
        form.primary.setOnClickListener(v -> {
            String t = title.getText().toString().trim();
            if (t.isEmpty() || t.length() > 120) { title.setError("Від 1 до 120 символів"); return; }
            form.dismiss();
            String list = app.suggestionTaskList();
            app.createGoalTask(t, notes.getText().toString().trim(), due[0], createdId -> {
                if (!createdId.isEmpty()) {
                    store.saveItem(new GoalModel.Item(
                        UUID.randomUUID().toString(), goal.id(), parentId, GoalModel.Kind.TASK,
                        t, GoalModel.taskRef(list, createdId), due[0], store.nextPosition(goal.id(), parentId),
                        false, false, null, System.currentTimeMillis()));
                }
            }, msg -> {
                app.toast(msg);
                openGoal(app, goal.id());
            });
        });
        form.showPrivate();
    }

    private static void createHabitStep(MainActivity app, GoalStore store, GoalModel.Goal goal, String parentId) {
        LinearLayout body = app.column();
        EditText title = LadForm.field(app, body, "Назва звички", "Наприклад: англійські слова", "", false);
        MaterialSwitch weekdays = new MaterialSwitch(app);
        weekdays.setText("Лише в будні");
        weekdays.setTextColor(app.INK);
        body.addView(weekdays);
        LadForm form = new LadForm(app, "Нова звичка для цілі", body);
        form.secondary.setOnClickListener(v -> { form.dismiss(); openGoal(app, goal.id()); });
        form.primary.setOnClickListener(v -> {
            String t = title.getText().toString().trim();
            if (t.isEmpty() || t.length() > 120) { title.setError("Від 1 до 120 символів"); return; }
            String id = app.habitsUi.addDraftId(HabitUi.dailyDraft(t, goal.title(), LocalDate.now(), weekdays.isChecked(), false));
            if (id != null) {
                store.saveItem(new GoalModel.Item(
                    UUID.randomUUID().toString(), goal.id(), parentId, GoalModel.Kind.HABIT,
                    t, GoalModel.habitRef(id), null, store.nextPosition(goal.id(), parentId),
                    false, false, null, System.currentTimeMillis()));
                app.toast("Звичку створено й прив’язано.");
            } else app.toast("Не вдалося зберегти звичку.");
            form.dismiss();
            openGoal(app, goal.id());
        });
        form.showPrivate();
    }

    private static void decompose(MainActivity app, GoalModel.Goal goal) {
        if (!LadAi.aiConfigured(app)) {
            app.toast("Налаштуй провайдера в розділі «ШІ».");
            openGoal(app, goal.id());
            return;
        }
        String providerName = LadAi.providerName(app);
        boolean canTasks = !app.suggestionTaskList().isEmpty();
        JSONObject payload = GoalModel.decomposePayload(goal, LocalDate.now(), canTasks);
        var consent = new MaterialAlertDialogBuilder(app)
            .setTitle("Декомпозиція через " + providerName + "?")
            .setMessage("Провайдер отримає лише назву цілі, її опис, термін і сьогоднішню дату. Щоденник, пам’ять і статистика не надсилаються.\n\n"
                + goal.title() + (goal.details().isEmpty() ? "" : "\n" + goal.details())
                + (goal.due() == null ? "" : "\nТермін: " + goal.due()))
            .setNegativeButton("Скасувати", (d, i) -> openGoal(app, goal.id()))
            .setPositiveButton("Надіслати", (d, i) -> runDecompose(app, goal, payload, canTasks))
            .create();
        LadForm.protect(app, consent);
        consent.show();
    }

    private static void runDecompose(MainActivity app, GoalModel.Goal goal, JSONObject payload, boolean canTasks) {
        LadAssistant.Provider provider = LadAi.newProvider(app, LadAssistantStore.secret(app, "key"));
        LadForm wait = new LadForm(app, "Розбиваю ціль…", app.column());
        wait.primary.setVisibility(View.GONE);
        AtomicBoolean cancelled = new AtomicBoolean();
        wait.onDismiss(() -> { cancelled.set(true); provider.cancel(); });
        wait.showPrivate();
        LocalDate today = LocalDate.now();
        AppExecutors.NETWORK.execute(() -> {
            List<GoalModel.PlanStage> parsed;
            try {
                String text = LadReview.text(provider.generate(payload, true));
                parsed = GoalModel.parsePlan(text, today, goal.due(), canTasks);
            } catch (Exception error) {
                parsed = null;
            }
            List<GoalModel.PlanStage> stages = parsed;
            app.runOnUiThread(() -> {
                if (cancelled.get() || app.isDestroyed() || app.isFinishing()) return;
                wait.dismiss();
                if (!app.assistantReady()) return;
                if (stages == null) {
                    app.toast("Не вдалося розібрати план від ШІ. Спробуй ще раз або додай етапи вручну.");
                    openGoal(app, goal.id());
                    return;
                }
                previewPlan(app, goal, stages, canTasks);
            });
        });
    }

    private static void previewPlan(MainActivity app, GoalModel.Goal goal,
                                    List<GoalModel.PlanStage> stages, boolean canTasks) {
        LinearLayout body = app.column();
        LadForm form = new LadForm(app, "Перевір етапи", body);
        body.addView(app.label("Познач кроки, які хочеш додати до цілі. Завдання Google створяться у вибраному списку й одразу прив’яжуться.",
            14, app.MUTED, false));
        List<CheckBox> allBoxes = new ArrayList<>();
        record Choice(int stageIdx, GoalModel.PlanStage stage, GoalModel.PlanItem item, CheckBox box) {}
        List<Choice> choices = new ArrayList<>();
        Runnable updateCount = () -> {
            long n = choices.stream().filter(c -> c.box.isChecked()).count();
            form.primary.setText("Додати · " + n);
        };
        Button toggleAll = app.action("Обрати все", () -> {
            boolean select = allBoxes.stream().anyMatch(b -> !b.isChecked());
            for (CheckBox b : allBoxes) b.setChecked(select);
            updateCount.run();
        });
        body.addView(toggleAll);
        for (int s = 0; s < stages.size(); s++) {
            GoalModel.PlanStage stage = stages.get(s);
            app.space(body, 8);
            String stHeader = stage.title() + (stage.due() == null ? "" : " · до " + stage.due());
            body.addView(app.label(stHeader, 16, app.INK, true));
            for (GoalModel.PlanItem item : stage.items()) {
                CheckBox box = new CheckBox(app);
                LadForm.styleCheck(app, box);
                String tag = switch (item.kind()) {
                    case "task" -> "Завдання Google";
                    case "habit" -> item.weekdays() ? "Звичка · будні" : "Звичка · щодня";
                    default -> item.daily() ? "Щоденна дія" : "Дія";
                };
                box.setText(item.title() + "\n" + tag + (item.date() == null ? "" : " · " + item.date()));
                box.setTextSize(14);
                box.setTextColor(app.INK);
                box.setChecked(false);
                box.setOnCheckedChangeListener((v, on) -> updateCount.run());
                body.addView(box);
                allBoxes.add(box);
                choices.add(new Choice(s, stage, item, box));
            }
        }
        updateCount.run();
        form.secondary.setOnClickListener(v -> { form.dismiss(); openGoal(app, goal.id()); });
        form.primary.setOnClickListener(v -> {
            Deque<Choice> queue = new ArrayDeque<>();
            for (Choice c : choices) if (c.box.isChecked()) queue.addLast(c);
            if (queue.isEmpty()) { app.toast("Познач хоча б один крок."); return; }
            form.dismiss();
            GoalStore store = new GoalStore(app);
            Map<Integer, String> createdStages = new HashMap<>();
            String taskList = canTasks ? app.suggestionTaskList() : "";
            int[] stats = {0, 0};
            Runnable[] next = {null};
            next[0] = () -> {
                if (app.isDestroyed() || app.isFinishing()) return;
                if (queue.isEmpty()) {
                    app.toast("Додано кроків: " + stats[0] + (stats[1] > 0 ? " · помилок: " + stats[1] : ""));
                    if (app.assistantReady()) openGoal(app, goal.id());
                    return;
                }
                Choice c = queue.removeFirst();
                String stageId = createdStages.computeIfAbsent(c.stageIdx, ignored -> {
                    String id = UUID.randomUUID().toString();
                    store.saveItem(new GoalModel.Item(id, goal.id(), "", GoalModel.Kind.STAGE,
                        c.stage.title(), "", c.stage.due(), store.nextPosition(goal.id(), ""),
                        false, false, null, System.currentTimeMillis()));
                    return id;
                });
                GoalModel.PlanItem item = c.item;
                if ("task".equals(item.kind()) && !taskList.isEmpty() && taskList.equals(app.suggestionTaskList())) {
                    boolean[] saved = {false};
                    app.createGoalTask(item.title(), item.details(), item.date(), createdId -> {
                        if (!createdId.isEmpty()) {
                            store.saveItem(new GoalModel.Item(
                                UUID.randomUUID().toString(), goal.id(), stageId, GoalModel.Kind.TASK,
                                item.title(), GoalModel.taskRef(taskList, createdId), item.date(),
                                store.nextPosition(goal.id(), stageId), false, false, null, System.currentTimeMillis()));
                            saved[0] = true;
                            stats[0]++;
                        }
                    }, msg -> {
                        if (!saved[0]) stats[1]++;
                        app.handler.post(next[0]);
                    });
                } else if ("habit".equals(item.kind())) {
                    String id = app.habitsUi.addDraftId(HabitUi.dailyDraft(
                        item.title(), item.details().isEmpty() ? goal.title() : item.details(),
                        item.date() == null ? LocalDate.now() : item.date(), item.weekdays(), false));
                    if (id != null) {
                        store.saveItem(new GoalModel.Item(
                            UUID.randomUUID().toString(), goal.id(), stageId, GoalModel.Kind.HABIT,
                            item.title(), GoalModel.habitRef(id), null,
                            store.nextPosition(goal.id(), stageId), false, false, null, System.currentTimeMillis()));
                        stats[0]++;
                    } else stats[1]++;
                    app.handler.post(next[0]);
                } else {
                    store.saveItem(new GoalModel.Item(
                        UUID.randomUUID().toString(), goal.id(), stageId, GoalModel.Kind.ACTION,
                        item.title(), "", item.daily() ? null : item.date(),
                        store.nextPosition(goal.id(), stageId), item.daily(), false, null, System.currentTimeMillis()));
                    stats[0]++;
                    app.handler.post(next[0]);
                }
            };
            next[0].run();
        });
        form.showPrivate();
    }

    private static List<Thought> shelfGoals(MainActivity app) {
        List<Thought> result = new ArrayList<>();
        JSONArray entries = ThoughtReminder.read(new LadAssistantStore(app));
        if (entries == null) return result;
        LocalDate today = LocalDate.now();
        for (int i = entries.length() - 1; i >= 0; i--) {
            JSONObject row = entries.optJSONObject(i);
            if (row == null) continue;
            try {
                Thought item = Thought.decode(row, today);
                if (item.kind() == Thought.Kind.GOAL) result.add(item);
            } catch (RuntimeException ignored) {}
        }
        return result;
    }

    private static void importFromShelf(MainActivity app, List<Thought> shelfGoals) {
        String[] names = shelfGoals.stream().map(Thought::title).toArray(String[]::new);
        new MaterialAlertDialogBuilder(app).setTitle("Імпорт цілі з «Думок»")
            .setItems(names, (d, i) -> editGoal(app, null, shelfGoals.get(i)))
            .setNegativeButton("Скасувати", (d, i) -> open(app, false)).show();
    }

    private static Map<String, List<GoalModel.Item>> groupByGoal(List<GoalModel.Item> all) {
        Map<String, List<GoalModel.Item>> map = new HashMap<>();
        for (GoalModel.Item item : all) map.computeIfAbsent(item.goalId(), ignored -> new ArrayList<>()).add(item);
        return map;
    }

    private static Map<String, GoalModel.LinkState> resolveStates(MainActivity app, GoalModel.Goal goal,
                                                                  List<GoalModel.Item> items, LocalDate today) {
        Map<String, GoalModel.LinkState> states = new HashMap<>();
        LocalDate since = goal.createdDate(ZoneId.systemDefault());
        for (GoalModel.Item item : items) {
            if (item.kind() == GoalModel.Kind.TASK) {
                GoalModel.Ref ref = GoalModel.parseRef(item.ref());
                if (ref == null) { states.put(item.ref(), GoalModel.LinkState.missing()); continue; }
                JSONObject task = findTask(app, ref.list(), ref.id());
                if (task == null) states.put(item.ref(), GoalModel.LinkState.missing());
                else {
                    boolean done = app.taskDone(ref.list(), task);
                    states.put(item.ref(), new GoalModel.LinkState(true, done, done ? 1.0 : 0.0,
                        done ? "Виконано" : "У роботі"));
                }
            } else if (item.kind() == GoalModel.Kind.HABIT) {
                GoalModel.Ref ref = GoalModel.parseRef(item.ref());
                if (ref == null) { states.put(item.ref(), GoalModel.LinkState.missing()); continue; }
                JSONObject habit = findHabit(app, ref.id());
                states.put(item.ref(), GoalModel.habitState(habit, today, since));
            }
        }
        return states;
    }

    private static JSONObject findTask(MainActivity app, String list, String id) {
        JSONArray entries = app.tasks.get(list);
        for (int i = 0; entries != null && i < entries.length(); i++) {
            JSONObject t = entries.optJSONObject(i);
            if (t != null && !t.optBoolean("deleted") && id.equals(t.optString("id"))) return t;
        }
        return null;
    }

    private static JSONObject findHabit(MainActivity app, String id) {
        JSONArray habits = app.data.optJSONArray("habits");
        for (int i = 0; habits != null && i < habits.length(); i++) {
            JSONObject h = habits.optJSONObject(i);
            if (h != null && !h.optBoolean("archived") && id.equals(h.optString("id"))) return h;
        }
        return null;
    }

    private static void bar(MainActivity app, LinearLayout parent, int percent) {
        LinearLayout track = app.row();
        track.setBackground(app.shape(app.SOFT, 4));
        int clamped = Math.max(0, Math.min(100, percent));
        if (clamped > 0) {
            View fill = new View(app);
            fill.setBackground(app.shape(app.GREEN, 4));
            track.addView(fill, new LinearLayout.LayoutParams(0, -1, clamped));
        }
        if (clamped < 100) {
            track.addView(new View(app), new LinearLayout.LayoutParams(0, -1, 100 - clamped));
        }
        parent.addView(track, new LinearLayout.LayoutParams(-1, app.dp(6)));
    }
}
