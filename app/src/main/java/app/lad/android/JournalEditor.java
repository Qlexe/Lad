package app.lad.android;

import android.app.*;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.text.*;
import android.text.style.StyleSpan;
import android.view.*;
import android.widget.*;
import com.google.android.material.chip.Chip;
import com.google.android.material.chip.ChipGroup;
import org.json.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.*;
import static app.lad.android.JournalStore.*;
import static app.lad.android.LadData.put;

final class JournalEditor {
    final JournalUi ui;
    final MainActivity app;
    final JSONObject item;
    final Dialog window;
    LinearLayout attachments;
    EditText text;
    private EditText transcript;
    private TextView transcriptStatus;
    private Button retryTranscript;
    private boolean transcribingAudio;
    private TextView enhancementStatus;
    private AtomicBoolean enhancement;
    Button audio;
    boolean finished,dirty;
    final Runnable autosave=this::flush;

    JournalEditor(JournalUi ui,JSONObject item) {
        this.ui=ui;app=ui.app;this.item=item;
        window=new Dialog(app,android.R.style.Theme_Material_Light_NoActionBar);
    }

    static CharSequence format(String source) {
        SpannableStringBuilder out=new SpannableStringBuilder();
        Matcher m=Pattern.compile("(\\*\\*|__)(.+?)\\1").matcher(source);
        int pos=0;
        while(m.find()) {
            out.append(source,pos,m.start());
            int offset=out.length();
            out.append(m.group(2));
            out.setSpan(new StyleSpan(m.group(1).equals("__")?Typeface.ITALIC:Typeface.BOLD),offset,out.length(),33);
            pos=m.end();
        }
        return out.append(source.substring(pos));
    }

    void change(String key,Object value) {
        put(item,key,value);dirty=true;
        if(text!=null) {
            text.removeCallbacks(autosave);
            text.postDelayed(autosave,400);
        }
    }

    void flush() {
        if(!dirty || finished) return;
        ui.store.put(item,"draft");
        dirty=false;
    }

    EditText field(LinearLayout parent,String key,String hint,boolean multi) {
        EditText field=LadForm.field(app,parent,"",hint,item.optString(key),multi);
        field.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s,int a,int b,int c) {}
            public void onTextChanged(CharSequence s,int a,int b,int c) {}
            public void afterTextChanged(Editable value) {change(key,value.toString());}
        });
        return field;
    }

    void open(boolean record) {
        LinearLayout root=app.column();
        root.setBackgroundColor(app.WHITE);
        root.setOnApplyWindowInsetsListener((v,insets)->{
            v.setPadding(app.dp(16),insets.getSystemWindowInsetTop()+app.dp(8),app.dp(16),
                insets.getSystemWindowInsetBottom()+app.dp(8));return insets;
        });
        window.getWindow().setFlags(
            android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        window.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN);
        LinearLayout header=app.row();
        header.addView(app.action("Закрити",()->{
            if(audioReady()) window.dismiss();
        }));
        header.addView(app.primary("Зберегти",this::save),new LinearLayout.LayoutParams(0,-2,1));
        root.addView(header);
        LinearLayout form=app.column();
        root.addView(app.scrollDialog(form),new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout dates=ui.strip(form);
        Button day=app.action(item.optString("day"),()->{});
        day.setOnClickListener(v->app.pickDate(JournalUi.date(item),d->{change("day",d.toString());day.setText(d.toString());}));
        dates.addView(day);
        Button time=app.action(item.optString("time").isEmpty()?"Час":item.optString("time"),()->{});
        time.setOnClickListener(v->{
            LocalTime t=item.optString("time").isEmpty()?LocalTime.now():LocalTime.parse(item.optString("time"));
            new TimePickerDialog(app,(d,h,m)->{String s=PowerSchedule.clock(h*60+m);change("time",s);time.setText(s);},
                t.getHour(),t.getMinute(),true).show();
        });
        dates.addView(time);
        dates.addView(app.action("Шаблони",this::templates));
        field(form,"title","Заголовок",false).setTextSize(21);
        text=field(form,"text","Що хочеш запам’ятати?",true);
        text.setMinLines(6);
        JournalMic mic=new JournalMic(app,app.ai,form,text);
        app.journalMic=mic;
        LinearLayout tools=ui.strip(form);
        ui.chip(tools,"Жирний",false,()->wrap("**"));
        ui.chip(tools,"Курсив",false,()->wrap("__"));
        ui.chip(tools,"• Список",false,()->text.getText().insert(Math.max(0,text.getSelectionStart()),"\n• "));
        ui.chip(tools,"Диктувати",false,()->{text.requestFocus();mic.click();});
        LinearLayout media=ui.strip(form);
        media.addView(app.action("＋ Фото, відео, аудіо",()->ui.media.pick(this)));
        audio=app.action("● Аудіозапис",()->ui.media.record(this));
        media.addView(audio);
        enhancementStatus=app.label("",14,app.MUTED,false);
        enhancementStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        enhancementStatus.setVisibility(View.GONE);
        form.addView(enhancementStatus);
        attachments=app.column();form.addView(attachments);redrawMedia();
        TextView transcriptLabel=app.label("Текст голосової нотатки",14,app.INK,true);
        form.addView(transcriptLabel);
        transcript=field(form,"transcript","",true);
        transcriptLabel.setLabelFor(transcript.getId());
        transcriptStatus=app.label("",14,app.MUTED,false);
        transcriptStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        transcriptStatus.setVisibility(View.GONE);
        form.addView(transcriptStatus);
        retryTranscript=app.action("Повторити розшифрування",()->{});
        retryTranscript.setVisibility(View.GONE);
        form.addView(retryTranscript);
        LinearLayout faces=app.column();form.addView(faces);mood(faces);
        LinearLayout levels=app.column();form.addView(levels);energy(levels);
        tags(form,"emotions","Емоції","Радість,Спокій,Сум,Злість,Тривога,Втома,Натхнення");
        tags(form,"factors","Чинники","Робота,Сім’я,Здоров’я,Сон,Фінанси,Відпочинок,Стосунки");
        field(form,"tags","Теги через кому",false);
        for(String[] pair:new String[][]{{"fav","Обране"},{"pin","Закріпити"},{"exclude","Виключити з аналізу ШІ"}})
            ui.box(form,pair[1],item.optBoolean(pair[0])).setOnCheckedChangeListener((v,b)->change(pair[0],b));
        form.addView(app.action("Відкинути чернетку",()->{
            if(ui.media.recording()) {app.toast("Спочатку заверши аудіозапис.");return;}
            if(transcribingAudio) {app.toast("Зачекай на розшифровку аудіо.");return;}
            finished=true;ui.store.remove("draft:"+item.optString("id"));window.dismiss();
        }));
        window.setContentView(root);
        ui.track(window);
        window.setOnDismissListener(d->{
            if(enhancement!=null) enhancement.set(true);
            ui.media.stop();
            flush();mic.close();app.journalMic=null;ui.editor=null;ui.dialogs.remove(window);
            if(!app.isDestroyed() && !app.isFinishing()) app.render();
        });
        window.show();
        if(record) ui.media.record(this);
    }

    boolean transcribingAudio() { return transcribingAudio; }

    private boolean audioReady() {
        if(enhancement!=null) {
            app.toast("Зачекай, поки «Лад» покращить аудіо.");
            return false;
        }
        ui.media.finishRecording(true);
        if(ui.media.recording()) return false;
        if(!transcribingAudio) return true;
        app.toast("Зачекай на розшифровку аудіо.");
        return false;
    }

    void transcribeAudio(String name) {
        if(finished || ui.editor!=this || transcribingAudio || !files(item).contains(name)) return;
        if(ui.media.recording()) {app.toast("Спочатку заверши аудіозапис.");return;}
        retryTranscript.setVisibility(View.GONE);
        if(!LadAi.whisperConfigured(app)) {
            showTranscriptStatus("Для розшифрування налаштуй Cloudflare Whisper у параметрах ШІ.",name);
            return;
        }
        transcribingAudio=true;
        window.setCancelable(false);
        showTranscriptStatus("Cloudflare розшифровує аудіо…",null);
        ui.media.transcribe(name,(text,error)->{
            transcribingAudio=false;
            window.setCancelable(true);
            if(finished || ui.editor!=this || !window.isShowing()) return;
            if(!files(item).contains(name)) {
                transcriptStatus.setVisibility(View.GONE);
                return;
            }
            if(!error.isEmpty()) {
                showTranscriptStatus(error,name);
                return;
            }
            String separator=transcript.getText().toString().isBlank()?"":"\n\n";
            transcript.append(separator+text.strip());
            flush();
            showTranscriptStatus("Розшифровку додано.",null);
        });
    }

    private void showTranscriptStatus(String message,String retryName) {
        transcriptStatus.setText(message);
        transcriptStatus.setVisibility(View.VISIBLE);
        if(retryName!=null) {
            retryTranscript.setOnClickListener(v->transcribeAudio(retryName));
            retryTranscript.setVisibility(View.VISIBLE);
        }
        transcriptStatus.post(()->transcriptStatus.requestRectangleOnScreen(
            new android.graphics.Rect(0,0,transcriptStatus.getWidth(),transcriptStatus.getHeight())));
    }

    void redrawMedia() {
        attachments.removeAllViews();
        JSONObject copies=item.optJSONObject("enhancedAudio");
        for(String name:files(item)) {
            if(JournalMedia.type(name).equals("Аудіо")) {
                if(copies!=null && copies.has(name)) {
                    attachments.addView(app.label("Покращена копія",14,app.INK,true));
                }
                ui.media.audioRow(attachments,name,()->{
                    if(name.endsWith(".m4a")) {
                        ui.choices("Аудіовкладення",new String[]{"Розшифрувати","Покращити голос","Прибрати"},choice->{
                            if(choice==0) {
                                ui.media.stopPlayback();
                                transcribeAudio(name);
                            } else if(choice==1) enhanceAudio(name);
                            else removeAttachment(name);
                        });
                    } else ui.choices("Аудіовкладення",new String[]{"Прибрати"},choice->removeAttachment(name));
                });
                continue;
            }
            LinearLayout row=app.row();attachments.addView(row);
            row.addView(app.action(JournalMedia.type(name)+" · Переглянути",()->ui.media.play(name)),
                new LinearLayout.LayoutParams(0,-2,1));
            row.addView(app.action("Прибрати",()->removeAttachment(name)));
        }
    }

    private void enhanceAudio(String source) {
        if(finished || ui.editor!=this || !files(item).contains(source)) return;
        if(enhancement!=null) {
            app.toast("«Лад» уже покращує аудіо.");
            return;
        }
        JSONObject existing=item.optJSONObject("enhancedAudio");
        if(existing!=null) {
            for(String name:files(item)) {
                if(source.equals(existing.optString(name))) {
                    app.toast("Покращена копія вже є в цьому записі.");
                    return;
                }
            }
        }
        AtomicBoolean cancelled=new AtomicBoolean();
        enhancement=cancelled;
        ui.media.stopPlayback();
        enhancementStatus.setText("Підготовка аудіо…");
        enhancementStatus.setVisibility(View.VISIBLE);
        ui.media.enhance(source,cancelled::get,percent->{
            if(enhancement==cancelled && window.isShowing() && !cancelled.get()) {
                enhancementStatus.setText("Покращення голосу · "+percent+"%");
            }
        },(name,error)->{
            enhancement=null;
            if(cancelled.get() || finished || ui.editor!=this || !window.isShowing()) return;
            if(!error.isEmpty()) {
                enhancementStatus.setText(error);
                return;
            }
            List<String> media=files(item);
            int index=media.indexOf(source);
            if(index<0) {
                enhancementStatus.setVisibility(View.GONE);
                return;
            }
            if(!media.contains(name)) media.add(index+1,name);
            JSONObject copies=item.optJSONObject("enhancedAudio");
            if(copies==null) copies=new JSONObject();
            put(copies,name,source);
            change("enhancedAudio",copies);
            change("media",new JSONArray(media));
            flush();
            enhancementStatus.setVisibility(View.GONE);
            redrawMedia();
        });
    }

    private void removeAttachment(String name) {
        var attachments=files(item);
        if(!attachments.remove(name)) return;
        JSONObject copies=item.optJSONObject("enhancedAudio");
        if(copies!=null && copies.has(name)) {
            copies.remove(name);
            change("enhancedAudio",copies);
        }
        change("media",new JSONArray(attachments));
        redrawMedia();
    }

    void mood(LinearLayout parent) {
        parent.removeAllViews();
        parent.addView(app.label("Настрій · "+MOODS[score(item)],15,app.INK,true));
        ui.faces(parent,score(item),v->{
            change("score",score(item)==v?0:v);change("mood",MOODS[score(item)]);mood(parent);
        });
    }

    void energy(LinearLayout parent) {
        parent.addView(app.label("Енергія",15,app.INK,true));
        ui.energyChoices(parent,item.optInt("energy"),value->{
            int selected=item.optInt("energy")==value?0:value;
            change("energy",selected);
            return selected;
        });
    }

    void tags(LinearLayout parent,String key,String label,String choices) {
        parent.addView(app.label(label,16,app.INK,true));
        var tags=field(parent,key,"Введи власні або обери нижче",false);
        ChipGroup group=new ChipGroup(app);
        group.setSingleLine(false);
        group.setChipSpacingHorizontal(app.dp(8));
        group.setChipSpacingVertical(app.dp(4));
        parent.addView(group,new LinearLayout.LayoutParams(-1,-2));
        int[][] states={{android.R.attr.state_checked},{}};
        ColorStateList fill=new ColorStateList(states,new int[]{app.SOFT,app.PAPER});
        ColorStateList ink=new ColorStateList(states,new int[]{app.ON_SOFT,app.INK});
        ColorStateList outline=new ColorStateList(states,new int[]{app.GREEN,app.OUTLINE});
        var existing=tagValues(tags.getText());
        for(String choice:choices.split(",")) {
            Chip chip=new Chip(app);
            chip.setText(choice);
            chip.setTextSize(14);
            chip.setEllipsize(TextUtils.TruncateAt.END);
            chip.setCheckable(true);
            chip.setCheckedIconVisible(false);
            chip.setChecked(existing.contains(choice));
            chip.setChipBackgroundColor(fill);
            chip.setTextColor(ink);
            chip.setChipStrokeColor(outline);
            chip.setChipStrokeWidth(app.dp(1));
            chip.setEnsureMinTouchTargetSize(true);
            chip.ensureAccessibleTouchTarget(app.dp(48));
            chip.setOnClickListener(v->{
                var values=tagValues(tags.getText());
                if(chip.isChecked()) values.add(choice);
                else values.remove(choice);
                tags.setText(String.join(", ",values));
            });
            group.addView(chip,new ChipGroup.LayoutParams(-2,-2));
        }
        tags.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence text,int start,int count,int after) {}
            public void onTextChanged(CharSequence text,int start,int before,int count) {}
            public void afterTextChanged(Editable text) {
                var selected=tagValues(text);
                for(int i=0;i<group.getChildCount();i++) {
                    Chip chip=(Chip)group.getChildAt(i);
                    chip.setChecked(selected.contains(chip.getText().toString()));
                }
            }
        });
    }

    private static Set<String> tagValues(CharSequence text) {
        var values=new LinkedHashSet<>(Arrays.asList(text.toString().strip().split("\\s*,\\s*")));
        values.remove("");
        return values;
    }

    void wrap(String marker) {
        int a=Math.max(0,text.getSelectionStart()),b=Math.max(a,text.getSelectionEnd());
        text.getText().insert(b,marker);text.getText().insert(a,marker);
        text.requestFocus();text.setSelection(a+2,b+2);
    }

    void templates() {
        var custom=ui.store.rows("template");
        List<String> labels=new ArrayList<>(List.of("Вільний запис","Ранок","Вечір","Вдячність","Важливий момент"));
        List<String> prompts=new ArrayList<>(List.of("","Як я почуваюся?\n\nЧого очікую від дня?\n",
            "Що вдалося?\n\nЩо було складним?\n","За що я сьогодні вдячний?\n","Що я хочу запам’ятати?\n"));
        for(var t:custom) {labels.add(t.optString("title"));prompts.add(t.optString("text"));}
        labels.add("＋ Зберегти текст як шаблон");
        ui.choices("Шаблони",labels.toArray(new String[0]),i->{
            if(i<prompts.size()) {text.append(prompts.get(i));return;}
            var t=entry(LocalDate.now());put(t,"title",item.optString("title").isBlank()?"Мій шаблон "+(custom.size()+1):item.optString("title"));
            put(t,"text",text.getText().toString());ui.store.put(t,"template");app.toast("Шаблон збережено");
        });
    }

    void save() {
        if(!audioReady()) return;
        if (JournalUi.words(item).isEmpty() && score(item)==0 && item.optInt("energy")==0 && files(item).isEmpty()) {
            app.toast("Додай текст, настрій або вкладення");return;
        }
        if(item.optString("mood").isEmpty()) put(item,"mood",MOODS[score(item)]);
        ui.store.put(item,"entry");finished=true;window.dismiss();
    }
}
