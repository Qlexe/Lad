package app.lad.android;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.pdf.PdfDocument;
import android.media.*;
import android.net.*;
import android.view.*;
import android.webkit.MimeTypeMap;
import android.widget.*;
import org.json.*;
import java.util.*;
import java.io.*;
import java.time.*;
import java.security.MessageDigest;
import java.util.concurrent.*;
import java.util.zip.*;
import static app.lad.android.JournalStore.*;

final class JournalMedia {
    final JournalUi ui;
    final MainActivity app;
    private static final AppExecutors.Serial AUDIO_RECORDING = new AppExecutors.Serial(AppExecutors.CAPTURE);
    private static final android.util.LruCache<String,Bitmap> THUMB_CACHE=new android.util.LruCache<>(
        Math.min(24*1024,Math.max(4*1024,(int)(Runtime.getRuntime().maxMemory()/1024/8)))) {
        @Override protected int sizeOf(String key,Bitmap value) { return Math.max(1,value.getByteCount()/1024); }
    };
    private final JournalAudioPlayer audioPlayer;
    private JournalEditor target;
    private JournalRecorder recorder;
    private JournalEditor recordingEditor;
    private boolean savingRecording;
    private boolean transcribeRecording;
    private boolean audioOnly;
    private int count=36;
    JournalMedia(JournalUi ui) {
        this.ui=ui;
        app=ui.app;
        audioPlayer=new JournalAudioPlayer(app,()->recording() || app.journalMic!=null && app.journalMic.active());
    }

    void audioRow(LinearLayout parent,String name,Runnable options) {
        audioPlayer.addRow(parent,new File(folder(app),name),options);
    }

    void stopPlayback() { audioPlayer.stop(); }

    static String type(String name) {
        if(name.matches(".*[.](mp4|mov|webm|mkv|3gp)")) return "Відео";
        if(name.matches(".*[.](m4a|mp3|aac|wav|ogg|flac)")) return "Аудіо";
        return "Фото";
    }

    void pick(JournalEditor editor) {
        target=editor;editor.flush();
        app.startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*")
            .addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true)
            .putExtra(Intent.EXTRA_MIME_TYPES,new String[]{"image/*","video/*","audio/*"}),872);
    }

    void export(boolean pdf) {
        app.startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT)
            .setType(pdf?"application/pdf":"application/zip").addCategory(Intent.CATEGORY_OPENABLE)
            .putExtra(Intent.EXTRA_TITLE,"Лад-"+LocalDate.now()+(pdf?".pdf":".zip")),pdf?873:874);
    }

    boolean result(int code,int result,Intent data) {
        if(code<872 || code>874) return false;
        if(result!=Activity.RESULT_OK || data==null) return true;
        if(code==872) {
            var uris=new ArrayList<Uri>();
            if(data.getClipData()!=null) {
                for(int i=0;i<data.getClipData().getItemCount();i++) uris.add(data.getClipData().getItemAt(i).getUri());
            } else if(data.getData()!=null) uris.add(data.getData());
            var editor=target;
            if(editor!=null) ui.access(()->{
                if(ui.editor==null) ui.edit(JournalUi.date(editor.item),editor.item,0,false);
                JournalEditor active=ui.editor;
                AppExecutors.IO.execute(()->{
                    for(Uri uri:uris) {
                        try(var input=app.getContentResolver().openInputStream(uri)) {
                            String mime=app.getContentResolver().getType(uri);
                            String ext=MimeTypeMap.getSingleton().getExtensionFromMimeType(mime);
                            if("audio/mp4".equals(mime)) ext="m4a";
                            if("image/jpeg".equals(mime)) ext="jpg";
                            if(ext==null || !ext.matches("jpg|png|webp|heic|gif|mp4|webm|mov|m4a|mp3|wav|ogg|aac|3gp|mkv|flac"))
                                throw new IOException();
                            String name=storeFile(app,input,ext,null);
                            app.runOnUiThread(()->add(active,name));
                        } catch(Exception e) { message("Не вдалося додати вкладення. Перевір формат і вільне місце."); }
                    }
                });
            });
        } else if(data.getData()!=null) ui.access(()->AppExecutors.IO.execute(()->{
            try(OutputStream stream=app.getContentResolver().openOutputStream(data.getData(),"wt")) {
                if(stream==null) throw new IOException();
                if(code==873) pdf(stream);else archive(stream);
                message("Експорт завершено");
            } catch(Exception e) { message("Не вдалося зберегти файл"); }
        }));
        return true;
    }

    void message(String text) { app.runOnUiThread(()->app.toast(text)); }

    static String storeFile(Context context,InputStream input,String ext,String expected) throws Exception {
        MessageDigest hash=MessageDigest.getInstance("SHA-256");
        File temp=File.createTempFile("import",".tmp",folder(context));
        try {
            try(OutputStream output=new FileOutputStream(temp)) {
                byte[] buffer=new byte[65536];
                for(int n;(n=input.read(buffer))!=-1;) {
                    hash.update(buffer,0,n);output.write(buffer,0,n);
                }
            }
            String name=String.format(Locale.ROOT,"%064x",new java.math.BigInteger(1,hash.digest()))+"."+ext;
            if(temp.length()==0 || expected!=null && !name.equals(expected)) throw new IOException();
            File file=new File(folder(context),name);
            if(!temp.renameTo(file) && !file.exists()) throw new IOException();
            return name;
        } finally { if(temp.exists()) temp.delete(); }
    }

    void add(JournalEditor editor,String name) {
        if(editor==null || editor.finished) {app.toast("Відкрий запис, щоб додати файл.");return;}
        List<String> list=files(editor.item);
        if(!list.contains(name)) list.add(name);
        editor.change("media",new JSONArray(list));editor.flush();
        if(editor==ui.editor) editor.redrawMedia();
    }

    void permission(boolean allowed) {
        if(allowed && target!=null && target==ui.editor) record(target);
        else app.toast("Потрібен доступ до мікрофона.");
    }

    boolean recording() { return recorder!=null; }

    void record(JournalEditor editor) {
        if(recorder!=null) {
            if(editor==recordingEditor && !savingRecording) finishRecording(true);
            return;
        }
        if(editor.transcribingAudio()) {app.toast("Зачекай на розшифровку аудіо.");return;}
        if(app.journalMic!=null && app.journalMic.active()) {app.toast("Спочатку заверши диктування.");return;}
        target=editor;
        if(app.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)!=android.content.pm.PackageManager.PERMISSION_GRANTED) {
            app.requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO},871);return;
        }
        stopPlayback();
        var session=new JournalRecorder();
        recorder=session;
        recordingEditor=editor;
        editor.audio.setText("■ Завершити запис");
        editor.window.setCancelable(false);
        AUDIO_RECORDING.execute(()->{
            File temp=null;
            String name=null;
            String status=null;
            boolean[] started={false};
            try {
                temp=File.createTempFile("voice",".m4a",app.getCacheDir());
                boolean interrupted=session.record(temp,noiseSuppressed->{
                    started[0]=true;
                    if(!noiseSuppressed) app.runOnUiThread(()->{
                        if(recorder==session && !savingRecording) app.toast("Запис без системного шумозаглушення");
                    });
                });
                if(started[0]) {
                    try(InputStream in=new FileInputStream(temp)) {
                        name=storeFile(app,in,"m4a",null);
                    }
                    if(interrupted) status="Мікрофон перервав запис. Збережено записаний фрагмент.";
                }
            } catch(Exception failure) {
                android.util.Log.w("LadJournalAudio","Journal recording failed",failure);
                status=started[0] ? "Не вдалося зберегти аудіо." : "Мікрофон недоступний.";
            } finally {
                if(temp!=null) temp.delete();
            }
            String saved=name, message=status;
            app.runOnUiThread(()->recordingComplete(session,editor,saved,message));
        });
    }

    void stop() {
        stopPlayback();
        finishRecording(false);
    }

    void finishRecording(boolean transcribe) {
        if(recorder==null) return;
        if(!savingRecording || !transcribe) transcribeRecording=transcribe;
        savingRecording=true;
        recordingEditor.audio.setText("Збереження аудіо…");
        recordingEditor.audio.setEnabled(false);
        recorder.stop();
    }

    private void recordingComplete(JournalRecorder session,JournalEditor editor,String name,String message) {
        if(recorder!=session) return;
        boolean transcribe=transcribeRecording;
        recorder=null;
        recordingEditor=null;
        savingRecording=false;
        transcribeRecording=false;
        editor.audio.setText("● Аудіозапис");
        editor.audio.setEnabled(true);
        editor.window.setCancelable(!editor.transcribingAudio());
        if(name!=null) add(editor,name);
        if(message!=null && !app.isDestroyed()) app.toast(message);
        if(name!=null && transcribe && editor.window.isShowing() && !app.isDestroyed()) editor.transcribeAudio(name);
    }

    void transcribe(String name,java.util.function.BiConsumer<String,String> complete) {
        AppExecutors.IO.execute(()->{
            String text="",error="";
            File copy=null;
            try {
                // LadVoice deletes its input. Preserve the attachment for playback and retries.
                copy=File.createTempFile("journal-transcript",".m4a",app.getCacheDir());
                java.nio.file.Files.copy(new File(folder(app),name).toPath(),copy.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                text=LadAi.transcribeNote(app,copy);
                if(text.isBlank()) error="У записі не розпізнано мовлення.";
            } catch(Exception e) {
                error="Не вдалося розшифрувати аудіо. Перевір мережу й налаштування Whisper.";
            } finally {
                if(copy!=null) copy.delete();
            }
            String result=text,message=error;
            app.runOnUiThread(()->complete.accept(result,message));
        });
    }

    void enhance(String name, java.util.function.BooleanSupplier cancelled,
                 java.util.function.IntConsumer progress,
                 java.util.function.BiConsumer<String,String> complete) {
        // Функцію локального покращення аудіо (CMGAN) видалено, щоб зменшити розмір APK.
        app.runOnUiThread(() -> complete.accept("", "Функцію покращення аудіо видалено."));
    }

    void thumbs(LinearLayout parent,JSONObject item,int max) {
        if(files(item).isEmpty()) return;
        var row=ui.strip(parent);
        int n=0;
        for(String name:files(item)) {
            if(++n>max) break;
            if(type(name).equals("Аудіо")) row.addView(app.action("▶ Аудіо",()->play(name)));
            else tile(row,name,()->play(name),false);
        }
    }

    private Bitmap bitmap(File file,int size) {
        BitmapFactory.Options options=new BitmapFactory.Options();
        options.inJustDecodeBounds=true;BitmapFactory.decodeFile(file.getPath(),options);
        options.inSampleSize=1;
        while(Math.max(options.outWidth,options.outHeight)/options.inSampleSize>size*2) options.inSampleSize*=2;
        options.inJustDecodeBounds=false;
        return BitmapFactory.decodeFile(file.getPath(),options);
    }

    void tile(LinearLayout parent,String name,Runnable action,boolean grid) {
        ImageView image=new ImageView(app);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        image.setBackground(app.shape(app.SOFT,14));image.setClipToOutline(true);
        image.setContentDescription(type(name));image.setOnClickListener(v->action.run());
        var params=new LinearLayout.LayoutParams(grid?0:app.dp(100),app.dp(104),grid?1:0);
        params.setMargins(4,4,4,4);parent.addView(image,params);
        String cacheKey=name+"@300";
        image.setTag(cacheKey);
        Bitmap cached=ui.locked()?null:THUMB_CACHE.get(cacheKey);
        if(cached!=null && !cached.isRecycled()) {
            image.setImageBitmap(cached);
            return;
        }
        image.setImageResource(type(name).equals("Відео")?android.R.drawable.ic_media_play:android.R.drawable.ic_menu_gallery);
        AppExecutors.IO.execute(()->{
            File file=new File(folder(app),name);
            try {
                Bitmap result;
                if(type(name).equals("Відео")) {
                    MediaMetadataRetriever retriever=new MediaMetadataRetriever();
                    try {
                        retriever.setDataSource(file.getPath());
                        result=retriever.getScaledFrameAtTime(0,MediaMetadataRetriever.OPTION_CLOSEST_SYNC,300,300);
                    } finally {retriever.release();}
                } else result=bitmap(file,300);
                if(result!=null) {
                    THUMB_CACHE.put(cacheKey,result);
                    app.runOnUiThread(()->{
                        if(!ui.locked() && cacheKey.equals(image.getTag()) && !result.isRecycled())
                            image.setImageBitmap(result);
                    });
                }
            } catch(Exception ignored) {}
        });
    }

    void gallery(LinearLayout parent,List<JSONObject> entries) {
        LinearLayout tabs=ui.strip(parent);
        ui.chip(tabs,"Фото й відео",!audioOnly,()->{audioOnly=false;app.render();});
        ui.chip(tabs,"Аудіо",audioOnly,()->{audioOnly=true;app.render();});
        app.space(parent,12);
        String last="";int index=0,shown=0;
        LinearLayout row=null;
        for(JSONObject item:entries) for(String file:files(item)) {
            if(type(file).equals("Аудіо")!=audioOnly) continue;
            if(++shown>count) {parent.addView(app.action("Ще",()->{count+=36;app.render();}));return;}
            String month=JournalUi.date(item).format(JournalUi.MONTH);
            if(!month.equals(last)) {
                if(!last.isEmpty()) app.space(parent,16);
                TextView heading=app.label(month,16,app.INK,true);
                heading.setAccessibilityHeading(true);
                parent.addView(heading);
                app.space(parent,6);
                last=month;index=0;
            }
            if(audioOnly) {
                LinearLayout recording=app.column();
                recording.setBackground(app.shape(app.WHITE,14));
                recording.setPadding(app.dp(12),app.dp(10),app.dp(12),app.dp(4));
                String title=item.optString("title").strip();
                if(!title.isEmpty()) recording.addView(app.label(title,16,app.INK,true));
                recording.addView(app.label(JournalUi.date(item).format(PowerUi.DATE),13,app.MUTED,false));
                audioRow(recording,file,null);
                LinearLayout.LayoutParams link=new LinearLayout.LayoutParams(-2,-2);
                link.gravity=Gravity.END;
                recording.addView(app.action("До запису",()->{
                    stopPlayback();
                    ui.detail(item);
                }),link);
                parent.addView(recording,new LinearLayout.LayoutParams(-1,-2));
                app.space(parent,6);
            }
            else {
                if(index++%3==0) {
                    row=app.row();
                    row.setWeightSum(3);
                    parent.addView(row,new LinearLayout.LayoutParams(-1,-2));
                }
                tile(row,file,()->ui.choices(type(file)+" · "+item.optString("day"),new String[]{"Відтворити","До запису"},
                    i->{if(i==0) play(file);else ui.detail(item);}),true);
            }
        }
        if(shown==0) {
            LinearLayout empty=app.card(parent,null);
            empty.setGravity(Gravity.CENTER_HORIZONTAL);
            empty.setPadding(app.dp(20),app.dp(28),app.dp(20),app.dp(28));
            ImageView icon=app.icon(audioOnly?R.drawable.lad_chat_mic:android.R.drawable.ic_menu_gallery,app.GREEN);
            icon.setBackground(app.shape(app.SOFT,16));
            icon.setPadding(app.dp(12),app.dp(12),app.dp(12),app.dp(12));
            icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            empty.addView(icon,new LinearLayout.LayoutParams(app.dp(48),app.dp(48)));
            app.space(empty,12);
            String message=ui.filtered()?"За цими фільтрами вкладень немає"
                :audioOnly?"Аудіозаписів поки немає":"Фото й відео поки немає";
            TextView label=app.label(message,16,app.MUTED,true);
            label.setGravity(Gravity.CENTER);
            empty.addView(label);
        }
    }

    void play(String name) {
        stopPlayback();
        File file=new File(folder(app),name);
        if(!file.isFile()) {app.toast("Вкладення відсутнє на телефоні.");return;}
        Dialog d=new Dialog(app,android.R.style.Theme_Material_NoActionBar);
        ui.track(d);
        LinearLayout body=app.column();body.setBackgroundColor(app.WHITE);
        body.setPadding(0,app.dp(35),0,app.dp(35));
        body.addView(app.action("Закрити",d::dismiss));
        if(type(name).equals("Фото")) {
            ImageView image=new ImageView(app);
            body.addView(image,new LinearLayout.LayoutParams(-1,0,1));
            AppExecutors.IO.execute(()->{Bitmap photo=bitmap(file,1600);app.runOnUiThread(()->image.setImageBitmap(photo));});
        } else {
            VideoView player=new VideoView(app);
            body.addView(player,new LinearLayout.LayoutParams(-1,0,1));
            MediaController controls=new MediaController(app);
            player.setMediaController(controls);controls.setAnchorView(player);
            player.setVideoPath(file.getPath());
            player.setOnPreparedListener(mp->{
                player.start();controls.show(0);
                LinearLayout speeds=ui.strip(body);
                for(float speed:new float[]{.75f,1,1.25f,1.5f,2})
                    ui.chip(speeds,speed+"×",false,()->mp.setPlaybackParams(mp.getPlaybackParams().setSpeed(speed)));
            });
            d.setOnDismissListener(v->{player.stopPlayback();ui.dialogs.remove(d);});
        }
        d.setContentView(body);d.show();
    }

    void archive(OutputStream stream) throws Exception {
        var data=new JSONObject();ui.store.snapshot(data);
        try(ZipOutputStream zip=new ZipOutputStream(stream)) {
            zip.putNextEntry(new ZipEntry("journal.json"));
            zip.write(data.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));zip.closeEntry();
            for(String name:mediaNames(data)) {
                zip.putNextEntry(new ZipEntry("media/"+name));
                try(InputStream in=new FileInputStream(new File(folder(app),name))) {transfer(in,zip);}
                zip.closeEntry();
            }
        }
    }

    static void transfer(InputStream in,OutputStream out) throws IOException {
        byte[] buffer=new byte[65536];
        for(int n;(n=in.read(buffer))!=-1;) out.write(buffer,0,n);
    }

    void pdf(OutputStream stream) throws Exception {
        PdfDocument doc=new PdfDocument();
        try {
            int page=0;
            android.text.TextPaint ink=new android.text.TextPaint(Paint.ANTI_ALIAS_FLAG);
            ink.setTextSize(14);ink.setColor(Color.BLACK);
            var entries=ui.store.rows("entry");
            if(entries.isEmpty()) throw new IOException();
            for(JSONObject entry:entries) {
                String text=entry.optString("day")+"  "+JournalUi.heading(entry)+"\n\n"+entry.optString("text")+"\n"+
                    entry.optString("transcript")+"\n"+entry.optString("tags")+"\n"+entry.optString("emotions");
                var layout=android.text.StaticLayout.Builder.obtain(text,0,text.length(),ink,507).build();
                int line=0;
                while(line<layout.getLineCount()) {
                    var sheet=doc.startPage(new PdfDocument.PageInfo.Builder(595,842,++page).create());
                    Canvas canvas=sheet.getCanvas();
                    int top=layout.getLineTop(line);
                    while(line<layout.getLineCount() && layout.getLineBottom(line)-top<=754) line++;
                    canvas.translate(44,44-top);canvas.clipRect(0,top,507,layout.getLineTop(line));
                    layout.draw(canvas);doc.finishPage(sheet);
                }
            }
            doc.writeTo(stream);
        } finally {doc.close();}
    }

    static Set<String> mediaNames(JSONObject data) {
        Set<String> names=new LinkedHashSet<>();
        for(JSONObject item:decode(data)) names.addAll(files(item));
        return names;
    }

    static void upload(LadData store,GoogleApi api,JSONObject data) throws Exception {
        JSONObject ids=new JSONObject();
        for(String name:mediaNames(data)) {
            File local=new File(folder(store.context),name);
            String id=api.mediaId(name);
            if(id==null && local.isFile()) {
                if(store.local.getBoolean("journalWifi",true)) {
                    var cm=store.context.getSystemService(ConnectivityManager.class);
                    var caps=cm.getNetworkCapabilities(cm.getActiveNetwork());
                    if(caps==null || !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))
                        throw new IOException("Для медіа потрібен Wi-Fi");
                }
                id=api.uploadMedia(local);
            }
            if(id!=null) ids.put(name,id);
        }
        data.put("journalFiles",ids);
    }

    static void download(Context app,GoogleApi api,JSONObject data) throws Exception {
        JSONObject ids=data.optJSONObject("journalFiles");
        if(ids==null) return;
        for(String name:mediaNames(data)) {
            if(!ids.has(name) || new File(folder(app),name).exists()) continue;
            api.downloadMedia(app,ids.getString(name),name);
        }
    }
}
