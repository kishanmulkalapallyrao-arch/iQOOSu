package dev.iqoosu.manager;

import android.app.Activity;
import android.content.pm.ApplicationInfo;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.graphics.drawable.Drawable;
import android.text.*;
import android.widget.*;
import java.util.*;
import java.util.function.Consumer;

final class AppPicker {
    static void show(Activity activity,String title,Consumer<String> selected){
        GlassDialog loading=new GlassDialog.Builder(activity).setTitle(title).setMessage("Loading installed apps?").setNegativeButton("Cancel",null).show();
        new Thread(()->{
            try {
            List<String[]> apps=new ArrayList<>();
            Map<String,Drawable> icons=new HashMap<>();
            for(ApplicationInfo app:activity.getPackageManager().getInstalledApplications(0)){
                if(activity.getPackageManager().getLaunchIntentForPackage(app.packageName)==null)continue;
                apps.add(new String[]{app.loadLabel(activity.getPackageManager()).toString(),app.packageName});
                icons.put(app.packageName,app.loadIcon(activity.getPackageManager()));
            }
            apps.sort(Comparator.comparing(a->a[0].toLowerCase(Locale.ROOT)));
            activity.runOnUiThread(()->{
                if(activity.isDestroyed()||activity.isFinishing()||!loading.isShowing())return;
                loading.dismiss();
                LinearLayout body=new LinearLayout(activity);body.setOrientation(1);int gap=GlassUi.dp(activity,16);body.setPadding(0,0,0,0);
                EditText search=new EditText(activity);search.setSingleLine(true);search.setHint("Search apps or packages");search.setTextColor(0xfff1edf5);search.setHintTextColor(0xffb6b0c2);search.setTextSize(14);search.setTypeface(android.graphics.Typeface.createFromAsset(activity.getAssets(),"fonts/Poppins-Regular.ttf"));search.setPadding(gap,gap/2,gap,gap/2);search.setBackground(GlassUi.surface(activity,false));search.setMinHeight(GlassUi.dp(activity,48));body.addView(search);
                ScrollView scroll=new ScrollView(activity);LinearLayout list=new LinearLayout(activity);list.setOrientation(1);scroll.addView(list);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,GlassUi.dp(activity,280));lp.topMargin=GlassUi.dp(activity,8);body.addView(scroll,lp);
                GlassDialog dialog=new GlassDialog.Builder(activity).setTitle(title).setView(body).setNegativeButton("Cancel",null).create();
                Runnable fill=()->{
                    list.removeAllViews();String query=search.getText().toString().trim().toLowerCase(Locale.ROOT);int count=0;
                    for(String[] app:apps){if(!(app[0]+" "+app[1]).toLowerCase(Locale.ROOT).contains(query))continue;if(count++>=40)continue;
                        LinearLayout row=new LinearLayout(activity);row.setGravity(Gravity.CENTER_VERTICAL);row.setPadding(GlassUi.dp(activity,10),GlassUi.dp(activity,10),GlassUi.dp(activity,10),GlassUi.dp(activity,10));row.setMinimumHeight(GlassUi.dp(activity,64));row.setBackground(GlassUi.ripple(activity,false));row.setFocusable(true);row.setContentDescription(app[0]+", "+app[1]);
                        ImageView icon=new ImageView(activity);icon.setImageDrawable(icons.get(app[1]));icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);LinearLayout.LayoutParams ip=new LinearLayout.LayoutParams(GlassUi.dp(activity,36),GlassUi.dp(activity,36));ip.setMarginEnd(GlassUi.dp(activity,12));row.addView(icon,ip);
                        LinearLayout words=new LinearLayout(activity);words.setOrientation(1);
                        TextView label=new TextView(activity);label.setText(app[0]);label.setTextSize(14);label.setTextColor(0xfff1edf5);label.setTypeface(Typeface.createFromAsset(activity.getAssets(),"fonts/Poppins-SemiBold.ttf"));label.setMaxLines(2);label.setEllipsize(TextUtils.TruncateAt.END);words.addView(label);
                        TextView pkg=new TextView(activity);pkg.setText(app[1]);pkg.setTextSize(11);pkg.setTextColor(0xffb6b0c2);pkg.setTypeface(Typeface.createFromAsset(activity.getAssets(),"fonts/Poppins-Regular.ttf"));pkg.setSingleLine(true);pkg.setEllipsize(TextUtils.TruncateAt.MIDDLE);words.addView(pkg);row.addView(words,new LinearLayout.LayoutParams(0,-2,1));
                        row.setOnClickListener(v->{dialog.dismiss();selected.accept(app[1]);});
                        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);p.bottomMargin=GlassUi.dp(activity,6);list.addView(row,p);
                    }
                    if(count==0||count>40){TextView note=new TextView(activity);note.setText(count==0?"No matching apps":"Search to narrow "+count+" apps");note.setTextColor(0xffb6b0c2);note.setTextSize(13);list.addView(note);}
                };
                search.addTextChangedListener(new TextWatcher(){public void beforeTextChanged(CharSequence s,int st,int c,int a){}public void onTextChanged(CharSequence s,int st,int before,int count){fill.run();}public void afterTextChanged(Editable e){}});
                fill.run();dialog.show();
            });
            } catch(RuntimeException error) {
                activity.runOnUiThread(()->{
                    if(activity.isDestroyed()||activity.isFinishing()||!loading.isShowing())return;
                    loading.dismiss();
                    new GlassDialog.Builder(activity).setTitle("Apps unavailable").setMessage("Could not load installed apps. Close this dialog and try again.").setPositiveButton("Close",null).show();
                });
            }
        },"IQOOSuAppPicker").start();
    }
}
