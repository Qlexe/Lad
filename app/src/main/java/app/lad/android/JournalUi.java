package app.lad.android;

import android.app.Dialog;
import android.app.TimePickerDialog;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.drawable.RippleDrawable;
import android.text.*;
import android.view.*;
import android.widget.*;
import androidx.appcompat.app.AlertDialog;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import org.json.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.function.*;
import static app.lad.android.JournalStore.*;
import static app.lad.android.LadData.put;

final class JournalUi {
    private static final DateTimeFormatter ENTRY_DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");
    final MainActivity app;
    final JournalStore store;
    final JournalMedia media;
    final JournalStats stats;
    final JournalReflection reflection;
    final SharedPreferences prefs;
    final Set<Dialog> dialogs = new HashSet<>();
    static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("LLLL yyyy",Locale.forLanguageTag("uk"));
    static final int[] COLORS = {0,0xffbd5663,0xffdc8549,0xffb29649,0xff399b89,0xff388353};
    boolean unlocked, gallery, returnToFeed;
    private int limit = 30;
    private String tag="", emotion="", category="";
    private int mood;
    private boolean favorites;
    private LocalDate start, end;
    JournalEditor editor;

    JournalUi(MainActivity app) {
        this.app=app;
        prefs=app.prefs();
        store=new JournalStore(app);
        media=new JournalMedia(this);
        stats=new JournalStats(this);
        reflection=new JournalReflection(this);
        AppExecutors.IO.execute(store::clean);
    }

    JSONObject snapshot() {
        JSONObject snapshot = copy(app.dataSnapshot());
        store.snapshot(snapshot);
        return snapshot;
    }

    boolean locked() { return prefs.getBoolean("journalLock",false) && !unlocked; }

    void access(Runnable action) {
        if (!locked()) action.run();
        else app.journalAuth(() -> { unlocked=true; app.render(); action.run(); });
    }

    void stop() {
        media.stop();
        if (editor!=null) editor.flush();
        if (prefs.getBoolean("journalLock",false)) {
            unlocked=false;
            app.clearJournalSearch();
            for (Dialog d : new ArrayList<>(dialogs)) d.dismiss();
        }
    }

    void track(Dialog d) {
        dialogs.add(d);
        d.setOnDismissListener(v -> dialogs.remove(d));
        if (prefs.getBoolean("journalLock",false) && d.getWindow()!=null)
            d.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    }

    AlertDialog show(MaterialAlertDialogBuilder builder) {
        AlertDialog d=builder.show();
        app.styleDialog(d);
        track(d);
        return d;
    }

    void panel(String title, LinearLayout body) {
        show(new MaterialAlertDialogBuilder(app).setTitle(title).setView(app.scrollDialog(body))
            .setNegativeButton("Закрити",null));
    }

    void choices(String title,String[] labels,IntConsumer selected) {
        show(new MaterialAlertDialogBuilder(app).setTitle(title).setItems(labels,(d,i)->selected.accept(i)));
    }

    LinearLayout strip(LinearLayout parent) {
        HorizontalScrollView scroll = new HorizontalScrollView(app);
        scroll.setHorizontalScrollBarEnabled(false);
        LinearLayout row = app.row();
        scroll.addView(row);
        parent.addView(scroll);
        return row;
    }

    void chip(LinearLayout row,String label,boolean selected,Runnable click) {
        var button=app.action(label,click);
        button.setPadding(app.dp(14),app.dp(4),app.dp(14),app.dp(4));
        styleChoice(button,selected,false);
        row.addView(button);
    }

    private void styleChoice(Button button,boolean selected,boolean outlined) {
        var background=app.shape(selected?app.SOFT:outlined?app.PAPER:android.graphics.Color.TRANSPARENT,14);
        if(outlined && !selected) background.setStroke(app.dp(1),app.OUTLINE);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf((app.GREEN & 0x00FFFFFF) | 0x24000000),
            background,app.shape(android.graphics.Color.WHITE,14)));
        button.setSelected(selected);
        button.setTextColor(selected?app.ON_SOFT:app.GREEN);
    }

    void faces(LinearLayout parent,int score,IntConsumer select) {
        moodChoices(parent,score,value->{select.accept(value);return score;});
    }

    private void moodChoices(LinearLayout parent,int score,IntUnaryOperator select) {
        ratingChoices(parent,score,value->FACES[value],value->MOODS[value],22,select);
    }

    void energyChoices(LinearLayout parent,int score,IntUnaryOperator select) {
        ratingChoices(parent,score,Integer::toString,value->"Енергія · "+value+" із 5",16,select);
    }

    private void ratingChoices(LinearLayout parent,int score,IntFunction<String> label,
                               IntFunction<String> description,int textSize,IntUnaryOperator select) {
        LinearLayout row=app.row();
        parent.addView(row,new LinearLayout.LayoutParams(-1,-2));
        for(int i=1;i<=5;i++) {
            int value=i;
            Button choice=app.action(label.apply(value),()->{
                int selected=select.applyAsInt(value);
                for(int j=0;j<row.getChildCount();j++)
                    styleChoice((Button)row.getChildAt(j),selected==j+1,false);
            });
            choice.setContentDescription(description.apply(value));
            choice.setTextSize(textSize);
            choice.setPadding(0,0,0,0);
            styleChoice(choice,i==score,false);
            row.addView(choice,new LinearLayout.LayoutParams(0,-2,1));
        }
    }

    void quick(LinearLayout panel,LocalDate day) {
        panel.addView(app.label("Як ти зараз почуваєшся?",16,app.INK,true));
        faces(panel,0,value->{
            LinearLayout form=app.dialogBody();
            EditText text=LadForm.field(app,form,"","Кілька слів за бажанням","",true);
            show(new MaterialAlertDialogBuilder(app).setTitle(FACES[value]+"  "+MOODS[value])
                .setView(app.scrollDialog(form)).setNegativeButton("Скасувати",null)
                .setNeutralButton("Докладніше",(d,w)->{
                    JSONObject item=entry(day);
                    put(item,"text",text.getText().toString());
                    edit(day,item,value,false);
                }).setPositiveButton("Зберегти",(d,w)->{
                    JSONObject item=entry(day);
                    put(item,"text",text.getText().toString());
                    put(item,"score",value);
                    put(item,"mood",MOODS[value]);
                    store.put(item,"entry");
                    app.render();
                }));
        });
        app.space(panel,8);
        LinearLayout row=app.row();
        Button write=app.primary("＋ Новий запис",()->edit(day,null,0,false));
        write.setPadding(app.dp(12),app.dp(6),app.dp(12),app.dp(6));
        row.addView(write,new LinearLayout.LayoutParams(0,-2,1));
        var mic=app.ai.iconButton(R.drawable.lad_chat_mic,"Записати аудіо",()->edit(day,null,0,true));
        var micPosition=new LinearLayout.LayoutParams(app.dp(48),app.dp(48));
        micPosition.setMarginStart(app.dp(8));
        row.addView(mic,micPosition);
        panel.addView(row);
    }

    void today(LinearLayout body,LocalDate day) {
        var panel=app.card(body,"Щоденник");
        if (locked()) { unlock(panel); return; }
        quick(panel,day);
        List<JSONObject> rows=store.range(day,day);
        if (!rows.isEmpty()) {
            var item=rows.get(0);
            panel.addView(app.label("Записів за день · "+rows.size(),14,app.MUTED,false));
            if (!prefs.getBoolean("journalHide",false)) summary(panel,item,true);
        }
        var row=strip(panel);
        chip(row,"Усі записи",false,()->{gallery=false;app.navigate(9);});
        chip(row,"Галерея",false,()->{gallery=true;app.navigate(9);});
    }

    void unlock(LinearLayout panel) {
        panel.addView(app.action("Розблокувати щоденник",()->access(()->{})));
    }

    void render(LinearLayout body) {
        if(locked()) { unlock(body); return; }
        LinearLayout tabs=strip(body);
        chip(tabs,"Записи",!gallery,()->{gallery=false;app.render();});
        chip(tabs,"Галерея",gallery,()->{gallery=true;app.render();});
        chip(tabs,filtered()?"Фільтри •":"Фільтри",filtered(),this::filter);
        chip(tabs,"Чернетки",false,()->saved("draft"));
        chip(tabs,"Кошик",false,()->saved("trash"));
        app.space(body,12);
        List<JSONObject> rows=store.rows("entry");
        rows.removeIf(item->!matches(item));
        rows.sort(Comparator.comparing(JournalStore::when).reversed());
        if(gallery) { media.gallery(body,rows); return; }
        quick(app.card(body,"Новий момент"),LocalDate.now());
        rows.sort(Comparator.comparing(item->!item.optBoolean("pin")));
        String last="";
        int shown=0;
        for(JSONObject item:rows) {
            if(shown++>=limit) break;
            String group=item.optBoolean("pin")?"Закріплені":date(item).format(PowerUi.DATE);
            if(!group.equals(last)) {
                TextView dateHeading=app.label(group,15,app.GREEN,true);
                dateHeading.setAccessibilityHeading(true);
                body.addView(dateHeading);
                app.space(body,8);
                last=group;
            }
            LinearLayout panel=app.card(body,null);
            String dateAndMood=(FACES[score(item)]+"  "+item.optString("time")).strip();
            if(!dateAndMood.isEmpty()) {
                TextView metadata=app.label(dateAndMood,16,app.MUTED,false);
                metadata.setContentDescription((item.optString("mood",MOODS[score(item)])+"  "+item.optString("time")).strip());
                panel.addView(metadata);
                app.space(panel,6);
            }
            String title=item.optString("title").strip();
            if(!title.isEmpty()) panel.addView(app.label(title,19,app.INK,true));
            summary(panel,item,false);
            media.thumbs(panel,item,3);
            app.space(panel,8);
            LinearLayout actions=strip(panel);
            boolean favorite=item.optBoolean("fav");
            Button star=app.action(favorite?"♥":"♡",()->{
                put(item,"fav",!item.optBoolean("fav")); store.put(item,"entry");app.render();
            });
            star.setTextSize(22);
            star.setContentDescription(favorite?"Вилучити з обраного":"Додати до обраного");
            styleChoice(star,favorite,false);
            actions.addView(star,new LinearLayout.LayoutParams(app.dp(48),-2));
            chip(actions,"Відкрити",false,()->detail(item));
            if(!item.optBoolean("exclude")) chip(actions,"✦ Рефлексія ШІ",false,()->reflection.choose(item,null,null));
            panel.setOnClickListener(v->detail(item));
        }
        if(rows.isEmpty()) body.addView(app.label(filtered()?"Зміни умови пошуку":"Тут з’являться твої записи.",15,app.MUTED,false));
        if(rows.size()>limit) body.addView(app.action("Показати ще",()->{limit+=30;app.render();}));
    }

    static LocalDate date(JSONObject item) { return LocalDate.parse(item.optString("day")); }
    static String heading(JSONObject item) {
        return (FACES[score(item)]+" "+item.optString("time")+"  "+item.optString("title")).trim();
    }
    static String words(JSONObject item) {
        return (item.optString("title")+" "+item.optString("text")+" "+item.optString("transcript")+" "+
            item.optString("tags")+" "+item.optString("emotions")+" "+item.optString("factors")).strip();
    }

    private void summary(LinearLayout parent,JSONObject item,boolean includeHeading) {
        String text = (item.optString("text")+"\n"+item.optString("transcript")+"\n"+item.optString("tags")).strip();
        if(text.isEmpty()) text=(includeHeading?heading(item)+" "+item.optString("mood"):item.optString("mood")).strip();
        if(text.isEmpty()) return;
        TextView label=app.label("",16,app.INK,false);
        label.setText(JournalEditor.format(text));
        label.setLineSpacing(app.dp(2),1f);
        label.setMaxLines(5);
        label.setEllipsize(TextUtils.TruncateAt.END);
        label.setOnClickListener(v->detail(item));
        parent.addView(label);
    }

    void detail(JSONObject item) {
        if(locked()) return;
        LinearLayout body=app.dialogBody();
        body.addView(app.label(item.optString("day")+"  "+item.optString("mood")+
            (item.optInt("energy")>0?" · Енергія "+item.optInt("energy")+"/5":""),14,app.GREEN,true));
        TextView text=app.label("",17,app.INK,false);
        text.setText(JournalEditor.format(item.optString("text")));
        text.setTextIsSelectable(true);
        body.addView(text);
        for(String key:List.of("transcript","tags","emotions","factors")) if(!item.optString(key).isBlank())
            body.addView(app.label(item.optString(key),15,app.MUTED,false));
        media.thumbs(body,item,Integer.MAX_VALUE);
        TextView context=app.label("",14,app.MUTED,false);
        context.setVisibility(View.GONE);
        body.addView(app.action("Контекст дня  ⌄",()->{
            context.setText(context(date(item)));
            context.setVisibility(context.getVisibility()==View.GONE?View.VISIBLE:View.GONE);
        }));
        body.addView(context);
        AlertDialog dialog=show(new MaterialAlertDialogBuilder(app).setTitle(heading(item))
            .setView(app.scrollDialog(body)).setNegativeButton("Закрити",null)
            .setPositiveButton("Редагувати",(d,w)->edit(date(item),item,0,false)));
        body.addView(app.action("У календарі",()->{dialog.dismiss();calendar(date(item));}));
        if(!item.optBoolean("exclude")) {
            reflection.history(body,item);
            body.addView(app.action("✦ Рефлексія ШІ",()->{dialog.dismiss();reflection.choose(item,null,null);}));
        }
        body.addView(app.action("До кошика",()->{
            dialog.dismiss(); store.put(item,"trash"); store.remove("draft:"+item.optString("id")); app.render();
        }));
    }

    String context(LocalDate day) {
        StringBuilder out=new StringBuilder();
        var entries=app.journalContext(day);
        for(var e:entries) out.append(e.done()?"✓ ":"• ").append(PowerSchedule.clock(e.start())).append(" ").append(e.title()).append("\n");
        for (var list:app.tasks.entrySet()) {
            for(int i=0;i<list.getValue().length();i++) {
                JSONObject task=list.getValue().optJSONObject(i);
                if(task==null || task.optBoolean("deleted") || !day.equals(MainActivity.taskDay(task))
                        || app.powerUi.taskTime(list.getKey(),task.optString("id"))!=null) continue;
                out.append(app.taskDone(list.getKey(),task)?"✓ ":"○ ").append(task.optString("title")).append("\n");
            }
        }
        JSONArray habits=LadStats.active(app.data);
        for(int i=0;i<habits.length();i++) {
            JSONObject h=habits.optJSONObject(i);
            if(HabitPlan.scheduled(h,day)) out.append(HabitPlan.done(h,day)?"✓ ":"○ ").append(h.optString("name")).append("\n");
        }
        return out+"Зайнято "+PowerUi.duration(DayScheduleUi.occupiedMinutes(entries))+" · Фокус "+stats.focus(day)+" хв";
    }

    void edit(LocalDate day,JSONObject item,int value,boolean record) {
        access(()->{
            if(media.recording()) {
                app.toast("Зачекай, поки «Лад» збереже аудіозапис.");
                return;
            }
            JSONObject source=item==null?entry(day):copy(item);
            String id=source.optString("id");
            if(id.startsWith("draft:")) put(source,"id",id.substring(6));
            else {
                var draft=store.query("id=?","draft:"+id);
                if(!draft.isEmpty()) {
                    source=draft.get(0);
                    put(source,"id",id);
                }
            }
            if(value>0) put(source,"score",value);
            editor=new JournalEditor(this,source);
            editor.open(record);
        });
    }

    void calendar(LocalDate day) { returnToFeed=app.journalScreen()==9; app.journalDate(day); }

    void dot(LinearLayout tile,LocalDate day) {
        if(locked()) return;
        boolean records=prefs.getBoolean("journalCalendar",true);
        boolean mood=prefs.getBoolean("journalMood",true);
        if(!records && !mood) return;
        var items=store.range(day,day);
        int level=(int)Math.round(items.stream().mapToInt(JournalStore::score).filter(v->v>0).average().orElse(0));
        if(items.isEmpty() || (!records && level==0)) return;
        var point=app.label(records?"● "+items.size():"●",12,mood && level>0?COLORS[level]:app.MUTED,true);
        point.setGravity(Gravity.CENTER);
        tile.addView(point);
        tile.setContentDescription(Objects.toString(tile.getContentDescription(),"")+
            (records?", записів "+items.size():"")+(mood && level>0?", "+MOODS[level]:""));
    }


    void day(LinearLayout parent,LocalDate day) {
        if(locked() || !prefs.getBoolean("journalCalendar",true)) return;
        var items=store.range(day,day);
        LinearLayout card=app.card(parent,"Щоденник · "+items.size());
        for(var item:items) card.addView(app.action(heading(item)+" "+item.optString("text").split("\\n",2)[0],
            ()->detail(item)));
        card.addView(app.action("＋ Додати запис",()->edit(day,null,0,false)));
        for(var item:store.range(day.minusYears(1),day.minusYears(1)))
            card.addView(app.action("Рік тому · "+heading(item),()->detail(item)));
    }

    boolean filtered() { return !tag.isEmpty() || !emotion.isEmpty() || !category.isEmpty() || mood!=0 || favorites || start!=null || end!=null; }
    boolean matches(JSONObject item) {
        if (!app.matchesSearch(words(item)) || favorites && !item.optBoolean("fav") || mood>0 && score(item)!=mood) return false;
        if(start!=null && date(item).isBefore(start) || end!=null && date(item).isAfter(end)) return false;
        return item.optString("tags").toLowerCase(Locale.ROOT).contains(tag) &&
            item.optString("emotions").toLowerCase(Locale.ROOT).contains(emotion) &&
            (category.isEmpty() || files(item).stream().anyMatch(file->JournalMedia.type(file).equals(category)));
    }

    CheckBox box(LinearLayout body,String title,boolean checked) {
        CheckBox b=new CheckBox(app);
        LadForm.styleCheck(app,b);
        b.setTextColor(app.INK); b.setText(title); b.setChecked(checked); body.addView(b);
        return b;
    }

    void filter() {
        LinearLayout body=app.dialogBody();
        var tags=LadForm.field(app,body,"Тег","",tag,false);
        var emotions=LadForm.field(app,body,"Емоція","",emotion,false);
        var fav=box(body,"Лише обране",favorites);
        app.space(body,12);
        body.addView(app.label("Настрій",14,app.INK,true));
        int[] value={mood};
        moodChoices(body,mood,score->{
            value[0]=value[0]==score?0:score;
            return value[0];
        });
        app.space(body,12);
        body.addView(app.label("Вкладення",14,app.INK,true));
        String[] kind={category};
        LinearLayout types=app.row();
        app.space(body,6);
        body.addView(types);
        for(String name:List.of("Фото","Відео","Аудіо")) {
            Button type=app.action(name,()->{});
            type.setPadding(app.dp(3),app.dp(4),app.dp(3),app.dp(4));
            styleChoice(type,name.equals(kind[0]),true);
            var position=new LinearLayout.LayoutParams(0,-2,1);
            if(types.getChildCount()>0) position.setMarginStart(app.dp(6));
            types.addView(type,position);
            type.setOnClickListener(v->{
                kind[0]=name.equals(kind[0])?"":name;
                for(int j=0;j<types.getChildCount();j++) {
                    Button option=(Button)types.getChildAt(j);
                    styleChoice(option,kind[0].contentEquals(option.getText()),true);
                }
            });
        }
        app.space(body,14);
        body.addView(app.label("Період",14,app.INK,true));
        app.space(body,6);
        LinearLayout period=app.row();
        body.addView(period);
        LocalDate[] dates={start,end};
        for(int i=0;i<2;i++) {
            int index=i;
            String prefix=i==0?"Від":"До";
            Button button=app.action(prefix+"\n"+(dates[i]==null?"Обрати":dates[i].format(ENTRY_DATE)),()->{});
            button.setPadding(app.dp(4),app.dp(6),app.dp(4),app.dp(6));
            styleChoice(button,dates[i]!=null,true);
            button.setOnClickListener(v->app.pickDate(dates[index]==null?LocalDate.now():dates[index],d->{
                dates[index]=d;
                button.setText(prefix+"\n"+d.format(ENTRY_DATE));
                styleChoice(button,true,true);
            }));
            var position=new LinearLayout.LayoutParams(0,-1,1);
            if(i>0) position.setMarginStart(app.dp(6));
            period.addView(button,position);
        }
        AlertDialog dialog=show(new MaterialAlertDialogBuilder(app).setTitle("Фільтри").setView(app.scrollDialog(body))
            .setNegativeButton("Назад",null).setNeutralButton("Скинути",(d,w)->{
                tag=emotion=category=""; start=end=null; mood=0;favorites=false;app.render();
            }).setPositiveButton("Показати",(d,w)->{
                tag=tags.getText().toString().toLowerCase(Locale.ROOT);
                emotion=emotions.getText().toString().toLowerCase(Locale.ROOT);
                start=dates[0];end=dates[1];mood=value[0];category=kind[0];favorites=fav.isChecked();app.render();
            }));
        Button reset=dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
        reset.setAllCaps(false);
        reset.setTextColor(app.GREEN);
    }

    void saved(String kind) {
        var rows=store.rows(kind);
        if(rows.isEmpty()) {app.toast("Тут поки порожньо");return;}
        choices(kind.equals("draft")?"Чернетки":"Відновити з кошика",rows.stream()
            .map(item->item.optString("day")+" "+heading(item)+" "+item.optString("text")).toArray(String[]::new),i->{
            var item=rows.get(i);
            if(kind.equals("draft")) edit(date(item),item,0,false);
            else {store.put(item,"entry");app.render();}
        });
    }

    LadAi.VoiceMode dictationMode() {
        return dictationMode(prefs.getString("journalDictationMode",""));
    }

    static LadAi.VoiceMode dictationMode(String saved) {
        for(LadAi.VoiceMode mode:LadAi.VoiceMode.values()) if(mode.name().equals(saved)) return mode;
        return LadAi.VoiceMode.CLOUD_RECORD;
    }

    void settings() {
        access(()->{
            LinearLayout form=app.dialogBody();
            Button modeButton=app.action("Диктування · "+dictationMode().label,()->{});
            modeButton.setOnClickListener(v->{
                LadAi.VoiceMode[] modes=LadAi.VoiceMode.values();
                String[] labels=Arrays.stream(modes).map(mode->mode.label).toArray(String[]::new);
                show(new MaterialAlertDialogBuilder(app).setTitle("Диктування у щоденнику")
                    .setSingleChoiceItems(labels,dictationMode().ordinal(),(dialog,index)->{
                        LadAi.VoiceMode mode=modes[index];
                        prefs.edit().putString("journalDictationMode",mode.name()).apply();
                        modeButton.setText("Диктування · "+mode.label);
                        dialog.dismiss();
                    }).setNegativeButton("Назад",null));
            });
            form.addView(modeButton);
            String[] keys={"journalTab","journalCalendar","journalMood","journalAnalytics","journalHide",
                BackupWorker.JOURNAL,"journalMedia","journalWifi"};
            String[] labels={"Вкладка щоденника","Записи в календарі","Настрій у календарі","Аналітика настрою",
                "Приховувати текст на «Сьогодні»","Щоденник у копії Google Диска","Копіювати медіа на Google Диск","Медіа лише через Wi-Fi"};
            for(int i=0;i<keys.length;i++) {
                String key=keys[i];
                box(form,labels[i],prefs.getBoolean(key,i!=4 && i!=6)).setOnCheckedChangeListener((v,b)->{
                    prefs.edit().putBoolean(key,b).apply(); app.render();
                });
            }
            form.addView(app.action(prefs.getBoolean("journalLock",false)?"Вимкнути захист":"Захистити біометрією або PIN",()->
                app.journalAuth(()->{
                    prefs.edit().putBoolean("journalLock",!prefs.getBoolean("journalLock",false)).apply();
                    unlocked=true;app.toast("Захист щоденника оновлено");app.render();
                })));
            form.addView(app.label("Нагадування",17,app.INK,true));
            for(int i=0;i<4;i++) JournalReminder.setting(this,form,i);
            form.addView(app.action("Експорт PDF",()->media.export(true)));
            form.addView(app.action("Архів ZIP",()->media.export(false)));
            panel("Щоденник",form);
        });
    }
}
