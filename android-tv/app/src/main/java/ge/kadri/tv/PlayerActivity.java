package ge.kadri.tv;

import android.app.*;
import android.os.*;
import android.view.*;
import android.widget.*;
import android.graphics.drawable.GradientDrawable;
import androidx.media3.common.*;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.session.MediaSession;
import androidx.media3.ui.PlayerView;
import org.json.*;
import java.util.*;

@androidx.media3.common.util.UnstableApi
public class PlayerActivity extends Activity {
    private PlayerView view;
    private TextView qualityButton, bufferingText;
    private ExoPlayer player;
    private MediaSession session;
    private Dialog recoveryDialog;
    private final Handler handler=new Handler(Looper.getMainLooper());
    private final BufferingWatchdog watchdog=new BufferingWatchdog();
    private final ArrayList<MediaItem> playlist=new ArrayList<>();
    private int index=0;
    private int qualityHeight=0, saveTicks=0;
    private final Set<String> qualityFallbacks=new HashSet<>();
    private long position=0;
    private boolean shouldPlay=true;
    private String referer;
    private final Runnable save=new Runnable(){public void run(){
        if(player==null)return;
        if(++saveTicks%3==0)savePosition();
        long now=SystemClock.elapsedRealtime();
        boolean buffering=player.getPlaybackState()==Player.STATE_BUFFERING||watchdog.retryPending();
        bufferingText.setVisibility(buffering?View.VISIBLE:View.GONE);
        if(buffering)bufferingText.setText(watchdog.retryPending()?"კავშირს ხელახლა ვცდი…":"იტვირთება · მზადაა "+player.getTotalBufferedDuration()/1000+" წმ");
        if(watchdog.shouldOffer(now,buffering,player.getPlayWhenReady()))showRecovery(player.getPlayerError());
        else if(watchdog.shouldRetry(now))player.prepare();
        handler.postDelayed(this,1000);
    }};
    @Override public void onCreate(Bundle state){
        super.onCreate(state);getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN|View.SYSTEM_UI_FLAG_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        view=new PlayerView(this);view.setKeepScreenOn(true);view.setShowNextButton(true);view.setShowPreviousButton(true);view.setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING);view.setControllerAutoShow(true);
        FrameLayout root=new FrameLayout(this);root.addView(view,new FrameLayout.LayoutParams(-1,-1));setContentView(root);
        qualityHeight=VideoQuality.preferred(getSharedPreferences("playback",0));
        qualityButton=new TextView(this);qualityButton.setId(View.generateViewId());qualityButton.setTextSize(14);qualityButton.setPadding(dp(16),dp(11),dp(16),dp(11));qualityButton.setFocusable(true);
        qualityButton.setOnClickListener(v->showQuality());qualityButton.setOnFocusChangeListener((v,focus)->styleAction(qualityButton,focus));styleAction(qualityButton,false);updateQualityLabel();
        FrameLayout.LayoutParams qp=new FrameLayout.LayoutParams(-2,-2,Gravity.TOP|Gravity.END);qp.setMargins(dp(24),dp(24),dp(24),0);root.addView(qualityButton,qp);
        bufferingText=new TextView(this);bufferingText.setTextColor(0xfff5f5f1);bufferingText.setTextSize(14);bufferingText.setPadding(dp(16),dp(11),dp(16),dp(11));bufferingText.setBackgroundColor(0xbb101114);bufferingText.setVisibility(View.GONE);
        FrameLayout.LayoutParams bp=new FrameLayout.LayoutParams(-2,-2,Gravity.TOP|Gravity.START);bp.setMargins(dp(24),dp(24),dp(24),0);root.addView(bufferingText,bp);
        view.setControllerVisibilityListener((PlayerView.ControllerVisibilityListener)visibility->qualityButton.setVisibility(visibility));
        try{
            JSONObject movie=new JSONObject(getIntent().getStringExtra("movie"));JSONArray sources=movie.getJSONArray("sources");int chosen=getIntent().getIntExtra("index",0);JSONObject selected=sources.getJSONObject(chosen);referer=movie.getString("url");
            String version = selected.optString("audioVersion");
            for(int i=0;i<sources.length();i++){
                if (!version.isEmpty() && i != chosen) continue;
                JSONObject source=sources.getJSONObject(i);if(!source.optString("season").equals(selected.optString("season"))||!source.optString("language").equals(selected.optString("language")))continue;
                if(i==chosen)index=playlist.size();String url=source.getString("url");
                String part = version.isEmpty() ? source.optString("episode") : version;
                String title = movie.getString("title") + (part.isEmpty() ? "" : " · " + part);
                playlist.add(new MediaItem.Builder().setUri(url).setMediaId(url).setMimeType(url.contains(".m3u8")?MimeTypes.APPLICATION_M3U8:MimeTypes.VIDEO_MP4).setMediaMetadata(new MediaMetadata.Builder().setTitle(title).build()).build());
            }
            position=getSharedPreferences("progress",0).getLong(selected.getString("url"),0);
            if(state!=null){index=state.getInt("index",index);position=state.getLong("position",position);shouldPlay=state.getBoolean("playing",true);}
        }catch(Exception e){Toast.makeText(this,"ვიდეოს მონაცემები ვერ გაიხსნა.",Toast.LENGTH_LONG).show();finish();}
    }
    private void initialize(){
        if(player!=null||playlist.isEmpty())return;
        DefaultHttpDataSource.Factory http=new DefaultHttpDataSource.Factory().setUserAgent("Mozilla/5.0 KadriTV/1.0").setDefaultRequestProperties(Collections.singletonMap("Referer",referer)).setConnectTimeoutMs(15000).setReadTimeoutMs(30000);
        player=new ExoPlayer.Builder(this).setMediaSourceFactory(new DefaultMediaSourceFactory(()->new VideoDataSource(http.createDataSource())).setLoadErrorHandlingPolicy(new VideoDataSource.ErrorPolicy())).setSeekBackIncrementMs(10000).setSeekForwardIncrementMs(10000).build();
        applyQuality();
        player.setAudioAttributes(new AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),true);
        player.setHandleAudioBecomingNoisy(true);view.setPlayer(player);session=new MediaSession.Builder(this,player).build();
        player.addListener(new Player.Listener(){
            @Override public void onPlayerError(PlaybackException error){
                android.util.Log.e("KadriPlayback",error.getErrorCodeName(),error);
                Throwable cause=error;boolean empty=false;while(cause!=null){if(cause instanceof VideoDataSource.EmptySegmentException)empty=true;cause=cause.getCause();}
                String key=(player.getCurrentMediaItem()==null?"":player.getCurrentMediaItem().mediaId)+"|"+qualityHeight;
                if(empty&&qualityHeight!=0&&qualityFallbacks.add(key)){qualityHeight=0;applyQuality();updateQualityLabel();Toast.makeText(PlayerActivity.this,"ამ ხარისხის მონაკვეთი მიუწვდომელია. ავტომატური რეჟიმით ვცდი.",Toast.LENGTH_LONG).show();restartAtCurrentPosition();return;}
                if(player.getPlayWhenReady()&&VideoDataSource.isTemporaryFailure(error)
                        &&watchdog.scheduleRetry(SystemClock.elapsedRealtime()))return;
                showRecovery(error);
            }
            @Override public void onTracksChanged(Tracks tracks){
                List<Integer> available=availableHeights();
                if(qualityHeight>0&&!available.isEmpty()&&!available.contains(qualityHeight)){qualityHeight=0;Toast.makeText(PlayerActivity.this,"არჩეული ხარისხი ამ ვიდეოზე არ არის. ავტომატურად ვარჩევ.",Toast.LENGTH_LONG).show();}
                applyQuality();updateQualityLabel();
            }
            @Override public void onVideoSizeChanged(VideoSize size){updateQualityLabel();}
            @Override public void onPositionDiscontinuity(Player.PositionInfo oldPosition,Player.PositionInfo newPosition,int reason){
                if(reason==Player.DISCONTINUITY_REASON_SEEK)resetWait();
            }
            @Override public void onPlayWhenReadyChanged(boolean playWhenReady,int reason){
                if(!playWhenReady)resetWait();
            }
            @Override public void onPlaybackStateChanged(int state){
                if(state==Player.STATE_READY||state==Player.STATE_ENDED){watchdog.reset();dismissRecovery();}
                if(state==Player.STATE_ENDED && player.getCurrentMediaItem()!=null)getSharedPreferences("progress",0).edit().remove(player.getCurrentMediaItem().mediaId).apply();
            }
        });
        player.setMediaItems(playlist,index,position);player.prepare();player.setPlayWhenReady(shouldPlay);view.requestFocus();handler.postDelayed(save,1000);
    }
    private int dp(int value){return Math.round(value*getResources().getDisplayMetrics().density);}
    private void styleAction(TextView button,boolean focus){GradientDrawable bg=new GradientDrawable();bg.setCornerRadius(dp(7));bg.setColor(focus?0xffc6f36b:0xdd1c2026);button.setBackground(bg);button.setTextColor(focus?0xff101114:0xffc6f36b);}
    private int actualHeight(){return player!=null&&player.getVideoFormat()!=null?player.getVideoFormat().height:0;}
    private void updateQualityLabel(){
        int actual=actualHeight();
        String label;
        if(qualityHeight==VideoQuality.MINIMUM)label=actual>0?"მინ. · "+actual+"p":"მინიმალური";
        else if(qualityHeight>0)label=qualityHeight+"p";
        else label=actual>0?"ავტო · "+actual+"p":"ავტო · 1080p-მდე";
        qualityButton.setText("ხარისხი: "+label+"  ▾");
    }
    private List<Integer> availableHeights(){
        TreeSet<Integer> heights=new TreeSet<>();if(player!=null)for(Tracks.Group group:player.getCurrentTracks().getGroups())if(group.getType()==C.TRACK_TYPE_VIDEO)for(int i=0;i<group.length;i++)if(group.isTrackSupported(i)&&group.getTrackFormat(i).height>0)heights.add(group.getTrackFormat(i).height);
        return new ArrayList<>(heights);
    }
    private void applyQuality(){
        if(player==null)return;
        int target=qualityHeight==VideoQuality.MINIMUM?VideoQuality.minimum(availableHeights()):qualityHeight;
        // Before the manifest arrives the lowest bitrate is the only usable constraint.
        TrackSelectionParameters.Builder p=player.getTrackSelectionParameters().buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_VIDEO).setForceHighestSupportedBitrate(false)
            .setForceLowestBitrate(target==VideoQuality.MINIMUM).setMaxVideoBitrate(Integer.MAX_VALUE).setMinVideoSize(0,0);
        if(target<=0)p.setMaxVideoSize(1920,1080);
        else{
            p.setMaxVideoSize(Integer.MAX_VALUE,target);
            TrackSelectionOverride match=null;
            int bestBitrate=Integer.MAX_VALUE;
            for(Tracks.Group group:player.getCurrentTracks().getGroups()){
                if(group.getType()!=C.TRACK_TYPE_VIDEO)continue;
                for(int i=0;i<group.length;i++){
                    Format format=group.getTrackFormat(i);
                    if(!group.isTrackSupported(i)||format.height!=target)continue;
                    int bitrate=format.bitrate>0?format.bitrate:Integer.MAX_VALUE;
                    if(match==null||(qualityHeight==VideoQuality.MINIMUM&&bitrate<bestBitrate)){
                        match=new TrackSelectionOverride(group.getMediaTrackGroup(),i);
                        bestBitrate=bitrate;
                    }
                }
            }
            if(match!=null)p.setOverrideForType(match);
        }
        TrackSelectionParameters parameters=p.build();if(!parameters.equals(player.getTrackSelectionParameters()))player.setTrackSelectionParameters(parameters);
    }
    private void tryQuality(int height){qualityHeight=height;updateQualityLabel();applyQuality();restartAtCurrentPosition();}
    private void showQuality(){
        if(player==null||isFinishing())return;
        List<Integer> heights=availableHeights();ArrayList<String> labels=new ArrayList<>();labels.add(VideoQuality.label(0));for(int h:heights)labels.add(h+"p");
        int current=qualityHeight==VideoQuality.MINIMUM?VideoQuality.minimum(heights):qualityHeight;
        int selected=current==0?0:heights.contains(current)?heights.indexOf(current)+1:-1;
        new AlertDialog.Builder(this).setTitle("ვიდეოს ხარისხი").setSingleChoiceItems(labels.toArray(new String[0]),selected,(d,w)->{
            d.dismiss();
            int height=w==0?0:heights.get(w-1);
            VideoQuality.save(getSharedPreferences("playback",0),height);
            tryQuality(height);
        }).setNegativeButton("დახურვა",null).show();
    }
    private void restartAtCurrentPosition(){
        if(player==null)return;
        index=player.getCurrentMediaItemIndex();position=player.getCurrentPosition();shouldPlay=player.getPlayWhenReady();
        dismissRecovery();watchdog.reset();player.stop();player.setMediaItems(playlist,index,position);player.prepare();player.setPlayWhenReady(shouldPlay);view.requestFocus();
    }
    private void dismissRecovery(){
        if(recoveryDialog!=null){recoveryDialog.dismiss();recoveryDialog=null;}
    }
    private void resetWait(){
        boolean pending=watchdog.retryPending();
        watchdog.reset();
        if(pending)player.prepare();
        if(player.getPlayerError()==null)dismissRecovery();
    }
    private void waitLonger(){
        watchdog.waitLonger(SystemClock.elapsedRealtime());
        // Keep the buffered bytes and the request in flight unless playback actually failed.
        if(player.getPlayerError()!=null)player.prepare();
        view.requestFocus();
    }
    private void recoveryAction(LinearLayout panel,String label,Runnable action){
        Button button=new Button(this);
        button.setFocusableInTouchMode(true);
        button.setAllCaps(false);button.setText(label);button.setTextSize(16);
        button.setPadding(dp(16),dp(10),dp(16),dp(10));
        button.setOnFocusChangeListener((v,focused)->styleAction(button,focused));
        styleAction(button,false);
        button.setOnClickListener(v->{dismissRecovery();action.run();});
        LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-1,-2);
        params.topMargin=dp(7);
        panel.addView(button,params);
    }
    private void showRecovery(PlaybackException error){
        if(player==null||isFinishing())return;
        if(error!=null)watchdog.reset();
        dismissRecovery();
        List<Integer> heights=availableHeights();
        int minimum=VideoQuality.minimum(heights);
        int current=actualHeight();
        if(current<=0)current=qualityHeight;
        int step=VideoQuality.intermediate(current,heights);

        Dialog dialog=new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout panel=new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(24),dp(20),dp(24),dp(24));
        TextView title=new TextView(this);
        title.setText(error==null?"ჩატვირთვა შეყოვნდა":"ვიდეო ვერ ჩაიტვირთა");
        title.setTextSize(21);title.setTextColor(0xfff5f5f1);
        panel.addView(title);
        TextView note=new TextView(this);
        note.setText(minimum>0&&minimum==current?minimum+"p უკვე ყველაზე დაბალი ხარისხია.":"ყურება იმავე ადგილიდან გაგრძელდება.");
        note.setTextSize(15);note.setTextColor(0xffbfc4cd);
        note.setPadding(0,dp(6),0,dp(9));panel.addView(note);
        if(error==null||VideoDataSource.isTemporaryFailure(error)){
            recoveryAction(panel,error==null?"კიდევ 1 წუთი ლოდინი":"ხელახლა ცდა და 1 წუთი ლოდინი",this::waitLonger);
        }
        String lowest=minimum>0?"მინიმალური ხარისხი · "+minimum+"p":"მინიმალური ხარისხი";
        recoveryAction(panel,lowest,()->tryQuality(VideoQuality.MINIMUM));
        if(step>0)recoveryAction(panel,step+"p-ით ცდა",()->tryQuality(step));
        recoveryAction(panel,"ხელახლა ცდა",this::restartAtCurrentPosition);
        recoveryAction(panel,"უკან",this::finish);
        ScrollView scroll=new ScrollView(this);
        scroll.addView(panel);
        dialog.setContentView(scroll);
        GradientDrawable bg=new GradientDrawable();bg.setCornerRadius(dp(14));bg.setColor(0xff101114);
        dialog.getWindow().setBackgroundDrawable(bg);
        dialog.setOnShowListener(d->panel.requestFocus());
        dialog.setOnCancelListener(d->{
            if(recoveryDialog!=dialog)return;
            recoveryDialog=null;
            if(error==null)waitLonger();else finish();
        });
        recoveryDialog=dialog;
        dialog.show();
        dialog.getWindow().setLayout(Math.min(dp(440),getResources().getDisplayMetrics().widthPixels-dp(48)),-2);
    }
    private void savePosition(){if(player!=null&&player.getCurrentMediaItem()!=null){index=player.getCurrentMediaItemIndex();position=player.getCurrentPosition();shouldPlay=player.getPlayWhenReady();String key=player.getCurrentMediaItem().mediaId;long duration=player.getDuration();if(duration>0&&position>=duration-10000)getSharedPreferences("progress",0).edit().remove(key).apply();else getSharedPreferences("progress",0).edit().putLong(key,position).apply();}}
    private void release(){handler.removeCallbacks(save);watchdog.reset();dismissRecovery();if(player!=null){savePosition();if(session!=null){session.release();session=null;}view.setPlayer(null);player.release();player=null;}}
    @Override protected void onStart(){super.onStart();initialize();}
    @Override protected void onStop(){release();super.onStop();}
    @Override protected void onDestroy(){release();super.onDestroy();}
    @Override protected void onSaveInstanceState(Bundle state){savePosition();state.putInt("index",index);state.putLong("position",position);state.putBoolean("playing",shouldPlay);super.onSaveInstanceState(state);}
    @Override public boolean dispatchKeyEvent(KeyEvent event){if(event.getKeyCode()==KeyEvent.KEYCODE_MENU){if(event.getAction()==KeyEvent.ACTION_DOWN&&event.getRepeatCount()==0)showQuality();return true;}if(qualityButton.hasFocus())return super.dispatchKeyEvent(event);return view.dispatchKeyEvent(event)||super.dispatchKeyEvent(event);}
    @Override public void onBackPressed(){if(view.isControllerFullyVisible())view.hideController();else super.onBackPressed();}
}
