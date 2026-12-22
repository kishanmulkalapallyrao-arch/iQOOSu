package dev.iqoosu.probe;

import android.app.Activity;
import android.media.*;
import android.os.Bundle;
import android.widget.TextView;

/** Short, low-level pulsing tone through a real application AudioTrack. */
public final class MusicProbeActivity extends Activity {
    private volatile boolean playing;
    private Thread worker;
    @Override public void onCreate(Bundle b){
        super.onCreate(b);
        TextView label=new TextView(this);label.setText("Monster Halo music test\nQuiet pulsing tone · 25 seconds\nPress Back to stop");label.setTextSize(22);label.setPadding(40,160,40,40);setContentView(label);
        playing=true;worker=new Thread(()->{
            int rate=48000;AudioTrack track=new AudioTrack.Builder().setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(new AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
                .setBufferSizeInBytes(19200).setTransferMode(AudioTrack.MODE_STREAM).build();
            try{track.play();short[] buf=new short[4800];long pos=0;
                while(playing&&pos<rate*25){for(int i=0;i<buf.length;i+=2){double pulse=(pos%(rate/2))<rate/6?1:.12;short v=(short)(2500*pulse*Math.sin(2*Math.PI*220*pos++/rate));buf[i]=v;buf[i+1]=v;}track.write(buf,0,buf.length);}
            }finally{track.stop();track.release();}
        },"HaloMusicProbe");worker.start();
    }
    @Override public void onDestroy(){playing=false;super.onDestroy();}
}
