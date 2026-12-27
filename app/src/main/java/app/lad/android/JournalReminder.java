package app.lad.android;

import android.app.*;
import android.content.*;
import android.widget.*;
import androidx.work.*;
import java.time.*;
import java.util.concurrent.TimeUnit;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

public final class JournalReminder extends Worker {
    private static final String[] LABELS={"Ранковий запис","Денна перевірка настрою","Вечірня рефлексія","Тижневий підсумок"};
    public JournalReminder(Context context, WorkerParameters params) {super(context,params);}

    static void setting(JournalUi ui,LinearLayout parent,int index) {
        var app=ui.app;
        String key="diaryReminder"+index;
        int minute=ui.prefs.getInt(key,-1);
        Button button=app.action(LABELS[index]+" · "+(minute<0?"Вимкнено":PowerSchedule.clock(minute)),()->{});
        button.setOnClickListener(v->{
            int current=ui.prefs.getInt(key,-1);
            int initial=current<0?new int[]{480,780,1260,1140}[index]:current;
            int[] time={initial};
            var form=app.dialogBody();
            Button clock=app.action(PowerSchedule.clock(initial),()->{});
            form.addView(clock);
            clock.setOnClickListener(view->new TimePickerDialog(app,(dialog,h,m)->{
                time[0]=h*60+m;clock.setText(PowerSchedule.clock(time[0]));
            },time[0]/60,time[0]%60,true).show());
            int mask=ui.prefs.getInt(key+"Days",index==3?64:127);
            CheckBox[] days=new CheckBox[7];
            for(int i=0;i<7;i++) days[i]=ui.box(form,DayOfWeek.of(i+1).getDisplayName(
                java.time.format.TextStyle.FULL,java.util.Locale.forLanguageTag("uk")),(mask&(1<<i))!=0);
            ui.show(new MaterialAlertDialogBuilder(app).setTitle(LABELS[index]).setView(app.scrollDialog(form))
                .setNegativeButton("Назад",null).setNeutralButton("Вимкнути",(d,w)->{
                    ui.prefs.edit().remove(key).apply();
                    WorkManager.getInstance(app).cancelUniqueWork(key);
                    button.setText(LABELS[index]+" · Вимкнено");
                }).setPositiveButton("Зберегти",(d,w)->{
                    int selected=0;
                    for(int i=0;i<7;i++) if(days[i].isChecked()) selected|=1<<i;
                    if(selected==0) {app.toast("Обери день тижня");return;}
                    app.requestHabitNotifications();
                    ui.prefs.edit().putInt(key,time[0]).putInt(key+"Days",selected).apply();
                    button.setText(LABELS[index]+" · "+PowerSchedule.clock(time[0]));
                    schedule(app,index);
                }));
        });
        parent.addView(button);
    }

    static void schedule(Context app,int index) {
        var prefs=new LadData(app).local;
        String key="diaryReminder"+index;
        int minute=prefs.getInt(key,-1),mask=prefs.getInt(key+"Days",0);
        if(minute<0 || mask==0) return;
        ZonedDateTime now=ZonedDateTime.now();
        var next=now.withHour(minute/60).withMinute(minute%60).withSecond(0).withNano(0);
        while(!next.isAfter(now) || (mask&(1<<(next.getDayOfWeek().getValue()-1)))==0) next=next.plusDays(1);
        WorkManager.getInstance(app).enqueueUniqueWork(key,ExistingWorkPolicy.REPLACE,
            new OneTimeWorkRequest.Builder(JournalReminder.class)
                .setInputData(new Data.Builder().putInt("index",index).build())
                .setInitialDelay(Duration.between(now,next).toMillis(),TimeUnit.MILLISECONDS).build());
    }

    @Override public Result doWork() {
        Context app=getApplicationContext();
        int i=getInputData().getInt("index",0);
        if(new LadData(app).local.getInt("diaryReminder"+i,-1)<0) return Result.success();
        if(android.os.Build.VERSION.SDK_INT<33 || app.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)==android.content.pm.PackageManager.PERMISSION_GRANTED) {
            var manager=app.getSystemService(NotificationManager.class);
            manager.createNotificationChannel(new NotificationChannel("journal","Щоденник",NotificationManager.IMPORTANCE_DEFAULT));
            Intent intent=new Intent(app,MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP|Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra("diaryTab",i==3).putExtra("diaryAction",i);
            var open=PendingIntent.getActivity(app,7800+i,intent,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
            manager.notify(7800+i,new Notification.Builder(app,"journal").setSmallIcon(R.drawable.lad_book)
                .setContentTitle("Лад · Щоденник").setContentText(LABELS[i]).setContentIntent(open).setAutoCancel(true).build());
        }
        schedule(app,i);
        return Result.success();
    }
}
