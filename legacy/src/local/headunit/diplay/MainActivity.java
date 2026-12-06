package local.headunit.diplay;
import android.app.*;import android.os.*;import android.content.*;import android.hardware.usb.*;import android.view.*;import android.widget.*;
import android.graphics.drawable.*;
import com.shilapi.xcertplay.airplay.CarPlayMediaButton;
import java.io.*;import java.net.*;import java.util.*;import java.util.concurrent.*;import org.json.*;

/** API17 wired CarPlay connection panel. */
public class MainActivity extends Activity {
 static volatile MainActivity active;final Handler uiHandler=new Handler();boolean resumed,connectPending,permissionPending,maintenance,startupBuilding=true,uiBuilt,portReceiverRegistered,splashFrameLogged;String connectionId="";long requestStartedAt,vpnPromptAt,vpnWaitMs;
 static boolean interactionBusy(){MainActivity a=active;return a!=null&&!a.closed&&(a.startupBuilding||a.busy||a.maintenance||a.videoCalibration.isActive()||a.permissionPending||a.connectPending||a.connecting||UsbAttachActivity.permissionFlowActive()||WiredService.awaitingPermission());}
 final ExecutorService worker=Executors.newSingleThreadExecutor();TextView status;ProjectionSurface preview;volatile boolean closed;volatile NetworkDeadline updateRequest;boolean busy;ScrollView controls;boolean connecting;boolean projectionMode,videoReady;ConnectionProgressView connectionProgress;View videoBlank;TextView resumeButton,operationStatus;LinearLayout actionRow;int actionCount;StartupSplashView startupSplash;long activityStartedAt;boolean firstFrameLogged;String uiStage="CONNECT_START";
 private ProjectionTouchInput projectionTouch;
 private static final String FRAME_RATE_ACTION="画面帧率";
 private static final String OEM_WINDOW_ACTION="原车弹窗";
 private static final String FEEDBACK_ACTION="问题反馈";
 private static final String NAV_SOUND_ACTION="导航音质";
 private NavigationAudioTrial navigationAudioTrial;
 private Boolean navigationTrialWideband;
 private static final String PROJECTION_WINDOW_PREFS="projection_window";
 private static final String KEEP_SYSTEM_BARS="keep_system_bars";
 private Button frameRateButton;
 private Button oemWindowButton;
 private Button callVolumeButton;
 private AlertDialog frameRateDialog;
 private AlertDialog oemWindowDialog;
 private AlertDialog callVolumeDialog;
 private boolean keepSystemBars;
 private ViewTreeObserver projectionRedrawObserver;
 private ViewTreeObserver.OnPreDrawListener projectionRedrawListener;
 private Runnable projectionRedrawTimeout;
 private final VideoCalibrationPanel videoCalibration=new VideoCalibrationPanel(this);
 public void onCreate(Bundle b){super.onCreate(b);active=this;startupBuilding=true;activityStartedAt=SystemClock.elapsedRealtime();getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);startupSplash=new StartupSplashView(this);setContentView(startupSplash);recordStartup("splash_attached");final StartupSplashView firstSplash=startupSplash;firstSplash.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener(){public boolean onPreDraw(){if(!splashFrameLogged){splashFrameLogged=true;recordStartup("splash_first_pre_draw");android.view.ViewTreeObserver tree=firstSplash.getViewTreeObserver();if(tree.isAlive())tree.removeOnPreDrawListener(this);}return true;}});if((getIntent().getBooleanExtra("auto_connect",false)||UsbManager.ACTION_USB_DEVICE_ATTACHED.equals(getIntent().getAction()))&&AutoUsbService.canConnect(this))connectPending=true;uiHandler.postDelayed(new Runnable(){public void run(){if(!closed)buildMainContent();}},32);}
 private void buildMainContent(){  LinearLayout root=new LinearLayout(this);root.setOrientation(1);root.setPadding(dp(22),dp(22),dp(22),dp(18));root.setBackgroundDrawable(panelBackground());
  LinearLayout header=new LinearLayout(this);header.setGravity(Gravity.CENTER_VERTICAL);header.setOrientation(0);
  ImageView logo=new ImageView(this);logo.setImageBitmap(startupSplash.logoBitmap());logo.setScaleType(ImageView.ScaleType.FIT_CENTER);LinearLayout.LayoutParams logoLp=new LinearLayout.LayoutParams(dp(50),dp(50));logoLp.rightMargin=dp(13);header.addView(logo,logoLp);
  LinearLayout brand=new LinearLayout(this);brand.setOrientation(1);TextView title=new TextView(this);title.setText("DiPlay");title.setTextSize(25);title.setTypeface(android.graphics.Typeface.create("sans-serif-medium",0));title.setTextColor(0xfff2f7fc);brand.addView(title);TextView subtitle=new TextView(this);subtitle.setText("\u6709\u7ebf CarPlay");subtitle.setTextSize(12);subtitle.setTextColor(0xff91a7bb);brand.addView(subtitle);header.addView(brand,new LinearLayout.LayoutParams(0,-2,1));
  TextView versionBadge=new TextView(this);String version="";try{version=getPackageManager().getPackageInfo(getPackageName(),0).versionName;}catch(Exception ignored){}versionBadge.setText(version.replace("-ncm-ready-retry-beta","").replace("-ui-polish-beta",""));versionBadge.setTextSize(10);versionBadge.setTextColor(0xff9ecfe0);versionBadge.setPadding(dp(9),dp(6),dp(9),dp(6));GradientDrawable badge=new GradientDrawable();badge.setColor(0xff132638);badge.setCornerRadius(dp(20));badge.setStroke(dp(1),0xff284457);versionBadge.setBackgroundDrawable(badge);header.addView(versionBadge);root.addView(header);
  TextView section=new TextView(this);section.setText("\u8fde\u63a5\u72b6\u6001");section.setTextSize(12);section.setTextColor(0xff7e9ab0);section.setPadding(0,dp(25),0,dp(8));root.addView(section);
  LinearLayout statusCard=new LinearLayout(this);statusCard.setOrientation(1);statusCard.setPadding(dp(16),dp(15),dp(16),dp(15));GradientDrawable cardBg=new GradientDrawable();cardBg.setColor(0xff111e2d);cardBg.setCornerRadius(dp(16));cardBg.setStroke(dp(1),0xff263c50);statusCard.setBackgroundDrawable(cardBg);
  LinearLayout statusLine=new LinearLayout(this);statusLine.setGravity(Gravity.CENTER_VERTICAL);View statusDot=new View(this);GradientDrawable dotBg=new GradientDrawable();dotBg.setColor(0xff38c7df);dotBg.setShape(GradientDrawable.OVAL);statusDot.setBackgroundDrawable(dotBg);LinearLayout.LayoutParams dotLp=new LinearLayout.LayoutParams(dp(9),dp(9));dotLp.rightMargin=dp(10);statusLine.addView(statusDot,dotLp);
  status=new TextView(this);status.setTextSize(16);status.setTypeface(android.graphics.Typeface.create("sans-serif-medium",0));status.setTextColor(0xffe6f0f8);status.setText("\u7b49\u5f85 iPhone");statusLine.addView(status);statusCard.addView(statusLine);
  operationStatus=new TextView(this);operationStatus.setTextSize(12);operationStatus.setTextColor(0xff91a8ba);operationStatus.setPadding(dp(19),dp(5),0,0);operationStatus.setText("\u63d2\u5165\u6570\u636e\u7ebf\u540e\u81ea\u52a8\u8fde\u63a5 CarPlay");operationStatus.setVisibility(View.VISIBLE);statusCard.addView(operationStatus);root.addView(statusCard);
  button(root,"\u8fde\u63a5",new Runnable(){public void run(){AutoUsbService.resume(MainActivity.this);connectPending=true;scheduleConnection(0);}});
  button(root,"\u505c\u6b62",new Runnable(){public void run(){stopConnection();}});
  TextView toolsLabel=new TextView(this);toolsLabel.setText("\u7248\u672c\u4e0e\u652f\u6301");toolsLabel.setTextSize(12);toolsLabel.setTextColor(0xff7e9ab0);toolsLabel.setPadding(0,dp(24),0,dp(2));root.addView(toolsLabel);
  button(root,"\u5728\u7ebf\u66f4\u65b0",new Runnable(){public void run(){CompatibilityTools.checkForUpdate(MainActivity.this);}});
  button(root,FEEDBACK_ACTION,new Runnable(){public void run(){CompatibilityTools.open(MainActivity.this);}});
  frameRateButton=button(root,FRAME_RATE_ACTION,new Runnable(){public void run(){showFrameRateDialog();}});
  oemWindowButton=button(root,OEM_WINDOW_ACTION,new Runnable(){public void run(){showOemWindowDialog();}});
  callVolumeButton=button(root,CallVolumePanel.TITLE,new Runnable(){
   @Override public void run(){showCallVolumeDialog();}
  });
  CallVolumeOptions.load(this);
  updateCallVolumeButton();
   if(NavigationSoundOptions.supported()){
    navigationAudioTrial=new NavigationAudioTrial(this);
    button(root,NAV_SOUND_ACTION,new Runnable(){public void run(){navigationAudioTrial.open();}});
   }
  keepSystemBars=getSharedPreferences(PROJECTION_WINDOW_PREFS,MODE_PRIVATE).getBoolean(KEEP_SYSTEM_BARS,false);
  updateFrameRateButton();
  updateOemWindowButton();
  resumeButton=new TextView(this);resumeButton.setText("\u8fd4\u56de CarPlay \u753b\u9762");resumeButton.setTextSize(14);resumeButton.setGravity(Gravity.CENTER);resumeButton.setTextColor(0xffdffaff);resumeButton.setPadding(0,dp(14),0,dp(14));GradientDrawable resumeBg=new GradientDrawable();resumeBg.setColor(0xff103449);resumeBg.setCornerRadius(dp(13));resumeBg.setStroke(dp(1),0xff28728a);resumeButton.setBackgroundDrawable(resumeBg);resumeButton.setVisibility(View.GONE);resumeButton.setOnClickListener(new View.OnClickListener(){public void onClick(View v){setProjectionMode(true);}});LinearLayout.LayoutParams resumeLp=new LinearLayout.LayoutParams(-1,-2);resumeLp.topMargin=dp(10);root.addView(resumeButton,resumeLp);
  Switch autoReconnect=new Switch(this);autoReconnect.setText("\u8fde\u63a5\u5931\u8d25\u540e\u81ea\u52a8\u91cd\u8bd5");autoReconnect.setTextColor(0xffd2deea);autoReconnect.setTextSize(13);autoReconnect.setChecked(AutoUsbService.autoReconnectEnabled(this));autoReconnect.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener(){public void onCheckedChanged(CompoundButton buttonView,boolean checked){AutoUsbService.setAutoReconnectEnabled(MainActivity.this,checked);}});LinearLayout autoCard=new LinearLayout(this);autoCard.setGravity(Gravity.CENTER_VERTICAL);autoCard.setPadding(dp(12),dp(4),dp(8),dp(4));GradientDrawable autoBg=new GradientDrawable();autoBg.setColor(0xff101a28);autoBg.setCornerRadius(dp(13));autoBg.setStroke(dp(1),0xff233649);autoCard.setBackgroundDrawable(autoBg);autoCard.addView(autoReconnect,new LinearLayout.LayoutParams(-1,-2));LinearLayout.LayoutParams autoLp=new LinearLayout.LayoutParams(-1,-2);autoLp.topMargin=dp(14);root.addView(autoCard,autoLp);
  TextView footer=new TextView(this);footer.setText("\u6295\u5c4f\u65f6\u6309\u8fd4\u56de\u952e\u6253\u5f00\u63a7\u5236\u9762\u677f");footer.setTextSize(11);footer.setTextColor(0xff71869b);footer.setPadding(0,dp(18),0,dp(4));root.addView(footer);
  preview=new ProjectionSurface(this);controls=new ScrollView(this);controls.setFillViewport(true);controls.setClipToPadding(false);controls.addView(root);FrameLayout outer=new FrameLayout(this);outer.setBackgroundColor(0xff050a12);outer.addView(preview,new FrameLayout.LayoutParams(-1,-1,Gravity.CENTER));videoBlank=new View(this);videoBlank.setBackgroundColor(0xff050a12);videoBlank.setClickable(false);outer.addView(videoBlank,new FrameLayout.LayoutParams(-1,-1));connectionProgress=new ConnectionProgressView(this);connectionProgress.setVisibility(View.GONE);outer.addView(connectionProgress,new FrameLayout.LayoutParams(-1,-1));
  controls.setBackgroundDrawable(panelBackground());int panelWidth=Math.min(dp(420),Math.max(dp(320),getResources().getDisplayMetrics().widthPixels*44/100));outer.addView(controls,new FrameLayout.LayoutParams(panelWidth,-1,Gravity.LEFT));ViewGroup splashParent=(ViewGroup)startupSplash.getParent();if(splashParent!=null)splashParent.removeView(startupSplash);outer.addView(startupSplash,new FrameLayout.LayoutParams(-1,-1));setContentView(outer);videoCalibration.attach(outer);recordStartup("content_attached");outer.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener(){public boolean onPreDraw(){if(!firstFrameLogged){firstFrameLogged=true;recordStartup("content_first_pre_draw");android.view.ViewTreeObserver tree=outer.getViewTreeObserver();if(tree.isAlive())tree.removeOnPreDrawListener(this);if(startupSplash!=null&&startupSplash.getVisibility()==View.VISIBLE){startupSplash.animate().cancel();startupSplash.animate().alpha(0f).setDuration(140).withEndAction(new Runnable(){public void run(){if(startupSplash!=null){startupSplash.setVisibility(View.GONE);startupSplash.setClickable(false);}}});}}return true;}});registerReceiver(portStatus,new IntentFilter("local.headunit.diplay.STATUS"));portReceiverRegistered=true;
   if(navigationAudioTrial!=null){navigationAudioTrial.attach(outer);startupSplash.bringToFront();}
   projectionTouch=new ProjectionTouchInput(this);
  preview.setOnTouchListener(projectionTouch);
  preview.getHolder().addCallback(new SurfaceHolder.Callback(){
   public void surfaceCreated(SurfaceHolder h){onProjectionSurfaceAvailable(h);}
   public void surfaceChanged(SurfaceHolder h,int format,int width,int height){onProjectionSurfaceAvailable(h);}
   public void surfaceDestroyed(SurfaceHolder h){projectionTouch.setEnabled(false);cancelProjectionRedraw();WiredService.detachSurface(MainActivity.this);lifecycle("surface_destroyed");}
  });
  uiBuilt=true;startupBuilding=false;if(resumed){restoreConnection();refreshVideoBlank();lifecycle("resume");}AutoUsbService.start(this);if((getIntent().getBooleanExtra("auto_connect",false)||UsbManager.ACTION_USB_DEVICE_ATTACHED.equals(getIntent().getAction()))&&AutoUsbService.canConnect(this))connectPending=true;if(connectPending)scheduleConnection(0);

 }
 private void recordStartup(final String stage){final long elapsed=Math.max(0,SystemClock.elapsedRealtime()-activityStartedAt);try{worker.execute(new Runnable(){public void run(){try{record(MainActivity.this,"APP_STARTUP",new JSONObject().put("stage",stage).put("elapsedMs",elapsed));}catch(Exception ignored){}}});}catch(RuntimeException ignored){}}

 int dp(int value){return Math.round(value*getResources().getDisplayMetrics().density);}
 void updateFrameRateButton() {
  frameRateButton.setText(FRAME_RATE_ACTION + " " + PlaybackOptions.read(this) + " FPS");
 }

 private void updateOemWindowButton(){
  oemWindowButton.setText(keepSystemBars?"原车弹窗 · 兼容":OEM_WINDOW_ACTION);
 }

 private void updateCallVolumeButton() {
  callVolumeButton.setText(CallVolumePanel.TITLE + " · " + CallVolumePanel.format(CallVolumeOptions.current()));
 }

 private void showCallVolumeDialog() {
  callVolumeDialog = CallVolumePanel.create(this, new Runnable() {
   @Override public void run() {
    updateCallVolumeButton();
    showOperation(CallVolumePanel.TITLE + " " + CallVolumePanel.format(CallVolumeOptions.current()) + " 已保存。");
   }
  });
  maintenance = true;
  callVolumeDialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
   @Override public void onDismiss(DialogInterface dialog) {
    callVolumeDialog = null;
    maintenance = false;
    if (!closed && connectPending) scheduleConnection(0);
   }
  });
  callVolumeDialog.show();
 }

 private void showOemWindowDialog(){
  final boolean[] selected={keepSystemBars};
  oemWindowDialog=new AlertDialog.Builder(this)
      .setTitle("原车弹窗显示")
      .setSingleChoiceItems(new String[]{"全屏投屏（默认）","保留系统栏（兼容原车空调等弹窗）"},keepSystemBars?1:0,
          new DialogInterface.OnClickListener(){public void onClick(DialogInterface dialog,int which){selected[0]=which==1;}})
      .setNegativeButton("取消",null)
      .setPositiveButton(connecting?"应用并返回投屏":"保存",new DialogInterface.OnClickListener(){
       public void onClick(DialogInterface dialog,int which){
        if(closed)return;
        keepSystemBars=selected[0];
        getSharedPreferences(PROJECTION_WINDOW_PREFS,MODE_PRIVATE).edit().putBoolean(KEEP_SYSTEM_BARS,keepSystemBars).apply();
        updateOemWindowButton();
        if(connecting)setProjectionMode(true);
        recordOemWindow("mode_selected","settings",0);
       }
      }).create();
  maintenance=true;
  oemWindowDialog.setOnDismissListener(new DialogInterface.OnDismissListener(){public void onDismiss(DialogInterface dialog){
   oemWindowDialog=null;
   maintenance=false;
   if(!closed&&connectPending)scheduleConnection(0);
  }});
  oemWindowDialog.show();
 }

 private void showFrameRateDialog() {
  final int[] rates = PlaybackOptions.rates();
  final int current = PlaybackOptions.read(this);
  final CharSequence[] labels = new CharSequence[rates.length];
  for (int index = 0; index < rates.length; index++) {
   int fps = rates[index];
   String description;
   switch (fps) {
    case 15: description = "低负载"; break;
    case 20: description = "较低负载"; break;
    case 30: description = "均衡"; break;
    case 60: description = "最高帧率"; break;
    default: description = "高帧率";
   }
   labels[index] = fps + " FPS · " + description;
  }
  final boolean[] compare = {false};
  frameRateDialog = new AlertDialog.Builder(this)
      .setTitle("画面帧率（下次连接生效）")
      .setSingleChoiceItems(labels, Arrays.binarySearch(rates, current), null)
      .setNegativeButton("取消", null)
      .setNeutralButton("自动对比", new DialogInterface.OnClickListener() {
       public void onClick(DialogInterface dialog, int which) { compare[0] = true; }
      })
      .setPositiveButton("保存", new DialogInterface.OnClickListener() {
       public void onClick(DialogInterface dialog, int which) {
        int index = ((AlertDialog) dialog).getListView().getCheckedItemPosition();
        if (closed || index < 0 || index >= rates.length) return;
        int fps = rates[index];
        PlaybackOptions.save(MainActivity.this, fps);
        updateFrameRateButton();
        showOperation("已保存 " + fps + " FPS。" + (connecting ? "停止后重新连接即可生效。" : "下次连接时生效。"));
       }
      }).create();
  maintenance = true;
  frameRateDialog.setOnDismissListener(new DialogInterface.OnDismissListener() {
   public void onDismiss(DialogInterface dialog) {
    frameRateDialog = null;
    maintenance = false;
    if (!closed && connectPending) scheduleConnection(0);
    if (compare[0]) showVideoCalibrationIntro();
   }
  });
  frameRateDialog.show();
 }

 private void showVideoCalibrationIntro() {
  if (closed || !resumed || busy || maintenance || videoCalibration.isActive()) return;
  if (!WiredService.isVideoReady() || !videoReady) {
   showOperation("先连上 CarPlay 并出画面，再打开「画面帧率」进行自动对比。");
   return;
  }
  new AlertDialog.Builder(this)
      .setTitle("自动对比画面流畅度")
      .setMessage("请停车后选择一组。\n基础组：" + VideoCalibrationPanel.Group.BASIC.describeRates()
          + "\n高帧率组：" + VideoCalibrationPanel.Group.HIGH.describeRates()
          + "，40、50、60 FPS 请按车机实际流畅度选择。\n\n程序会自动切换档位。每轮请打开同一个列表并按提示持续滑动约 15 秒。采样时按返回键可取消。")
      .setNegativeButton("取消", null)
      .setNeutralButton("开始高帧对比", new DialogInterface.OnClickListener() {
       public void onClick(DialogInterface dialog, int which) { videoCalibration.start(VideoCalibrationPanel.Group.HIGH); }
      })
      .setPositiveButton("开始基础对比", new DialogInterface.OnClickListener() {
       public void onClick(DialogInterface dialog, int which) { videoCalibration.start(VideoCalibrationPanel.Group.BASIC); }
      }).show();
 }

 Drawable panelBackground(){GradientDrawable d=new GradientDrawable(GradientDrawable.Orientation.TL_BR,new int[]{0xf5121f30,0xf60b1421,0xf6080e18});d.setStroke(dp(1),0x222f5368);return d;}
 Drawable buttonBackground(String label,boolean pressed){boolean primary=label.equals("\u8fde\u63a5"),stop=label.equals("\u505c\u6b62");int color=primary?(pressed?0xff126880:0xff0e7899):stop?(pressed?0xff3b4755:0xff202d3b):(pressed?0xff263e52:0xff19293a);int stroke=primary?0xff35b8d3:stop?0xff465b6d:0xff344c60;GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(14));d.setStroke(dp(1),stroke);return d;}
 Button button(LinearLayout r,final String label,final Runnable action){
  Button b=new Button(this);
  b.setText(label);b.setAllCaps(false);b.setTextSize(14);
  b.setTypeface(android.graphics.Typeface.create("sans-serif-medium",0));
  b.setTextColor(label.equals("\u8fde\u63a5")?0xfff4fcff:0xffe2edf6);
  StateListDrawable states=new StateListDrawable();
  states.addState(new int[]{android.R.attr.state_pressed},buttonBackground(label,true));
  states.addState(new int[]{},buttonBackground(label,false));
  b.setBackgroundDrawable(states);b.setPadding(dp(6),0,dp(6),0);
  b.setOnClickListener(new View.OnClickListener(){public void onClick(View v){
   if(label.equals("\u505c\u6b62")){action.run();return;}
   if(videoCalibration.isActive())return;
   boolean allowedDuringConnection=FEEDBACK_ACTION.equals(label)||OEM_WINDOW_ACTION.equals(label)
        ||NAV_SOUND_ACTION.equals(label)||CallVolumePanel.TITLE.equals(label)
       ||(videoReady&&FRAME_RATE_ACTION.equals(label));
   if(connecting&&!allowedDuringConnection){showOperation("请先停止连接，再进行这项操作");return;}
   if(busy||maintenance){showOperation("正在处理上一项操作，请稍候");return;}
   action.run();
  }});
  if(actionCount%2==0){
   actionRow=new LinearLayout(this);actionRow.setOrientation(0);
   LinearLayout.LayoutParams row=new LinearLayout.LayoutParams(-1,-2);
   row.topMargin=dp(10);r.addView(actionRow,row);
  }
  LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,dp(50),1);
  if(actionCount%2==0)lp.rightMargin=dp(5);else lp.leftMargin=dp(5);
  actionRow.addView(b,lp);actionCount++;
  return b;
 }
 void stopConnection(){if(videoCalibration.isActive()){videoCalibration.cancel();return;}stopConnectionCore(true);}
 void stopConnectionForCalibration(){stopConnectionCore(false);}
 void reconnectForNavigationTrial(boolean wideband){
  stopConnectionCore(false);
  navigationTrialWideband=wideband;
  AutoUsbService.resume(this);
  connectPending=true;
  scheduleConnection(0);
 }
 void stopConnectionCore(){stopConnectionCore(true);}
 private void stopConnectionCore(boolean userRequested){requestStartedAt=0;vpnWaitMs=0;navigationTrialWideband=null;if(userRequested)AutoUsbService.pause(this);connectPending=false;permissionPending=false;uiHandler.removeCallbacks(tryConnection);uiHandler.removeCallbacks(checkProjectionReady);connectionId="stopped-"+UUID.randomUUID();WiredService.stop(this);connecting=false;videoReady=false;uiStage="STOPPED";setProjectionMode(false);show("\u5df2\u505c\u6b62\u8fde\u63a5\u3002\u91cd\u65b0\u63d2\u62d4\u6216\u70b9\u51fb\u201c\u8fde\u63a5\u201d\u53ef\u6062\u590d\u3002");}
 void scheduleConnection(long delay){uiHandler.removeCallbacks(tryConnection);if(!closed)uiHandler.postDelayed(tryConnection,delay);}
 // Legacy probe helpers: no UI entry points remain, kept only so dormant probe classes still compile.
 interface Work{String run()throws Exception;}
 void task(final Work job){task("capability",job);}
 void task(final String phase,final Work job){if(busy)return;busy=true;showOperation("正在处理…");worker.execute(new Runnable(){public void run(){String msg;try{msg=job.run();}catch(Throwable e){msg="操作未完成："+e.getClass().getSimpleName();}final String result=msg;runOnUiThread(new Runnable(){public void run(){busy=false;if(!closed)showOperation(result);}});}});}
 void showOperation(String s){if(!closed&&operationStatus!=null){operationStatus.setText(s);operationStatus.setVisibility(View.VISIBLE);}}
 void show(String s){if(closed||s==null)return;if(connecting){status.setText("\u6b63\u5728\u8fde\u63a5 iPhone");if(connectionProgress!=null)connectionProgress.setStage(uiStage,s);}else status.setText(s);}
 void setConnectionStage(String stage,String message){if(stage!=null&&!stage.isEmpty())uiStage=stage;if(connectionProgress!=null)connectionProgress.setStage(uiStage,message);if(status!=null)status.setText("VIDEO_READY".equals(uiStage)?"CarPlay \u5df2\u8fde\u63a5":"\u6b63\u5728\u8fde\u63a5 iPhone");}
 void refreshVideoBlank(){
  if(videoBlank!=null)videoBlank.setVisibility(connecting&&videoReady?View.GONE:View.VISIBLE);
  if(connectionProgress!=null)connectionProgress.setVisibility(projectionMode&&connecting&&!videoReady?View.VISIBLE:View.GONE);
  refreshProjectionTouch();
  if(navigationAudioTrial!=null)navigationAudioTrial.refresh();
 }
 private void refreshProjectionTouch(){
  if(projectionTouch!=null)projectionTouch.setEnabled(!closed&&resumed&&hasWindowFocus()
   &&projectionMode&&connecting&&videoReady&&isProjectionSurfaceReady());
 }
 void setProjectionMode(boolean enabled){
  projectionMode=enabled;
  refreshVideoBlank();
  controls.setVisibility(enabled?View.GONE:View.VISIBLE);
  if(resumeButton!=null)resumeButton.setVisibility(!enabled&&connecting?View.VISIBLE:View.GONE);
  if(!enabled&&connecting&&operationStatus!=null)operationStatus.setText(videoReady?
      "CarPlay 正在显示，点击按钮返回投屏":"连接进行中，可点击按钮查看进度");
  boolean fullscreen=enabled&&!keepSystemBars;
  if(fullscreen!=fullscreenWindow()){
   if(fullscreen)getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
   else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
  }
  if(enabled)requestProjectionRedraw("enter_projection");
  else cancelProjectionRedraw();
  preview.post(new Runnable(){public void run(){if(!closed)try{
   record(MainActivity.this,"projection_layout",new JSONObject().put("projectionMode",projectionMode)
       .put("panelVisible",controls.getVisibility()==View.VISIBLE).put("surfaceWidth",preview.getWidth())
       .put("surfaceHeight",preview.getHeight()).put("windowWidth",preview.getRootView().getWidth())
       .put("windowHeight",preview.getRootView().getHeight()));
  }catch(Exception ignored){}}});
 }

 private boolean fullscreenWindow(){
  return (getWindow().getAttributes().flags&WindowManager.LayoutParams.FLAG_FULLSCREEN)!=0;
 }

 private void recordOemWindow(String phase,String reason,long redrawMs){
  View decor=getWindow().getDecorView();
  android.graphics.Rect buffer=preview.getHolder().getSurfaceFrame();
  String summary="phase="+phase+" reason="+reason+" connection="+connectionId
      +" keepSystemBars="+keepSystemBars+" fullscreen="+fullscreenWindow()
      +" projectionMode="+projectionMode+" focused="+hasWindowFocus()+" resumed="+resumed
      +" videoReady="+videoReady+" surfaceValid="+isProjectionSurfaceReady()
      +" view="+preview.getWidth()+"x"+preview.getHeight()
      +" buffer="+buffer.width()+"x"+buffer.height()+" window="+decor.getWidth()+"x"+decor.getHeight()
      +" redrawMs="+redrawMs;
  try{record(this,"PROJECTION_OEM_WINDOW",new JSONObject().put("phase",phase)
      .put("uptimeMs",SystemClock.elapsedRealtime()).put("diagnosticSummary",summary));}catch(Exception ignored){}
 }

 private void requestProjectionRedraw(final String reason){
  if(closed||!resumed||!hasWindowFocus()||!projectionMode||!videoReady
      ||!isProjectionSurfaceReady()||projectionRedrawListener!=null)return;
  View decor=getWindow().getDecorView();
  projectionRedrawObserver=decor.getViewTreeObserver();
  final long start=SystemClock.elapsedRealtime();
  projectionRedrawListener=new ViewTreeObserver.OnPreDrawListener(){public boolean onPreDraw(){
   cancelProjectionRedraw();
   recordOemWindow("redraw_pre_draw",reason,SystemClock.elapsedRealtime()-start);
   return true;
  }};
  projectionRedrawObserver.addOnPreDrawListener(projectionRedrawListener);
  projectionRedrawTimeout=new Runnable(){public void run(){
   cancelProjectionRedraw();
   recordOemWindow("redraw_no_pre_draw",reason,SystemClock.elapsedRealtime()-start);
  }};
  uiHandler.postDelayed(projectionRedrawTimeout,700);
  // Redraw this window when the OEM panel returns focus. The decoder and Surface buffers stay in place.
  decor.postInvalidateOnAnimation();
 }

 private void cancelProjectionRedraw(){
  if(projectionRedrawObserver!=null&&projectionRedrawObserver.isAlive())
   projectionRedrawObserver.removeOnPreDrawListener(projectionRedrawListener);
  if(projectionRedrawTimeout!=null)uiHandler.removeCallbacks(projectionRedrawTimeout);
  projectionRedrawObserver=null;
  projectionRedrawListener=null;
  projectionRedrawTimeout=null;
 }
 static final class ProjectionSurface extends SurfaceView {
  private ProjectionConfig config;

  ProjectionSurface(Context context){
   super(context);
   ProjectionConfig active = WiredService.currentProjectionConfig();
   setProjectionConfig(active != null ? active : ProjectionConfig.detect(context));
  }

  void setProjectionConfig(ProjectionConfig next){
   if(config != null && config.width == next.width && config.height == next.height)return;
   config = next;
   getHolder().setFixedSize(config.width, config.height);
   requestLayout();
  }

  @Override protected void onMeasure(int widthSpec, int heightSpec){
   int width = View.MeasureSpec.getSize(widthSpec);
   int height = View.MeasureSpec.getSize(heightSpec);
   setMeasuredDimension(config.fitWidth(width,height), config.fitHeight(width,height));
  }
 }
 static void record(Context c,String name,JSONObject details)throws Exception{
  if("WHEEL_KEY".equals(name)&&details.has("keyCode")){
   int code=details.optInt("keyCode",-1);
   if(!isWheelDiagnosticKey(code)&&!(isLegacyVendorKeyCode(code)&&
    "vendor_nontext".equals(details.optString("keyCandidate"))))return;
  }
  DiagnosticLog.record(c,name,details);
 }

 final Runnable tryConnection=new Runnable(){public void run(){if(closed||!resumed||!connectPending||permissionPending)return;if(videoCalibration.isActive()){connectPending=false;return;}if(busy||maintenance||UsbAttachActivity.permissionFlowActive()){scheduleConnection(500);return;}if(WiredService.isBusy()){scheduleConnection(500);return;}if(preview==null||!preview.getHolder().getSurface().isValid()){scheduleConnection(100);return;}connectPending=false;requestConnection();}};
 void requestConnection(){if(connecting||permissionPending)return;if(!resumed||!preview.getHolder().getSurface().isValid()){connectPending=true;scheduleConnection(100);return;}if(WiredService.isBusy()){connectPending=true;scheduleConnection(500);return;}if(requestStartedAt==0)requestStartedAt=SystemClock.elapsedRealtime();try{record(this,"NETWORK_BACKEND_SELECTED",new JSONObject().put("backend","lwip_userland_ncm").put("vpnRequired",false).put("ipv4",false).put("ipv6",true).put("tcp",true).put("udp",true).put("uptimeMs",SystemClock.elapsedRealtime()));}catch(Exception ignored){}connectPort();}
 protected void onNewIntent(Intent i){super.onNewIntent(i);setIntent(i);try{record(this,"ACTIVITY_INTENT",new JSONObject().put("action",i.getAction()).put("autoConnect",i.getBooleanExtra("auto_connect",false)).put("connecting",connecting).put("connectPending",connectPending).put("usbPermissionPending",WiredService.awaitingPermission()).put("elapsedMs",SystemClock.elapsedRealtime()));}catch(Exception ignored){}if(videoCalibration.isActive())return;if(!i.getBooleanExtra("auto_connect",false))AutoUsbService.start(this);if((i.getBooleanExtra("auto_connect",false)||UsbManager.ACTION_USB_DEVICE_ATTACHED.equals(i.getAction()))&&AutoUsbService.canConnect(this)&&!connecting){connectPending=true;scheduleConnection(0);}}
 protected void onResume(){super.onResume();resumed=true;if(uiBuilt){restoreConnection();refreshVideoBlank();lifecycle("resume");}else recordStartup("activity_resumed_before_content");if(connectPending)scheduleConnection(0);videoCalibration.onResume();}
 protected void onPause(){
  resumed=false;
  refreshProjectionTouch();
  videoCalibration.onPause();
  cancelProjectionRedraw();
  // A translucent OEM panel can pause a still-visible projection. Keep its
  // decoder attached until the Surface is destroyed or the Activity is hidden.
  if(uiBuilt)lifecycle("pause");
  uiHandler.removeCallbacks(tryConnection);
  uiHandler.removeCallbacks(checkProjectionReady);
  super.onPause();
 }
 protected void onStop(){
  if(uiBuilt){
   lifecycle("background");
   WiredService.detachSurface(this);
  }
  super.onStop();
 }
 public static boolean wheelProbeActive(){return false;}
 static boolean isWheelDiagnosticKey(int code){
  return code==KeyEvent.KEYCODE_VOLUME_UP||code==KeyEvent.KEYCODE_VOLUME_DOWN||
   code==KeyEvent.KEYCODE_VOLUME_MUTE||code==KeyEvent.KEYCODE_MUTE||
   code==KeyEvent.KEYCODE_CALL||code==KeyEvent.KEYCODE_ENDCALL||
   code==KeyEvent.KEYCODE_MEDIA_STOP||code==KeyEvent.KEYCODE_MEDIA_FAST_FORWARD||
   code==KeyEvent.KEYCODE_MEDIA_REWIND||code==KeyEvent.KEYCODE_MEDIA_RECORD||
   CarPlayMediaButton.INSTANCE.forKeyCode(code,true)!=null||
   CarPlayMediaButton.INSTANCE.opensSiri(code)||CarPlayMediaButton.INSTANCE.opensSiriWhileCarPlay(code);
 }
 static boolean isLegacyVendorKeyCode(int code){return Build.VERSION.SDK_INT==17&&code>=300&&code<=511;}
 private boolean isProjectedVendorKey(KeyEvent event){
  return isLegacyVendorKeyCode(event.getKeyCode())&&projectionMode&&hasWindowFocus()&&
   WiredService.isVideoReady()&&event.getScanCode()>0&&
   (event.getFlags()&(KeyEvent.FLAG_SOFT_KEYBOARD|KeyEvent.FLAG_VIRTUAL_HARD_KEY))==0&&
   !event.isPrintingKey()&&event.getUnicodeChar()==0;
 }
 @Override public void onWindowFocusChanged(boolean focused){
  super.onWindowFocusChanged(focused);
  if(closed)return;
  if(uiBuilt){
   if(focused&&resumed){
    synchronizeVideoReady("window_focus");
    requestProjectionRedraw("window_focus");
   }else cancelProjectionRedraw();
   refreshProjectionTouch();
   if(connecting)lifecycle(focused?"focus_gained":"focus_lost");
  }
  try{
   final JSONObject details=new JSONObject().put("keyPath","activity_dispatch")
    .put("keyDecision",focused?"observer_focused":"observer_unfocused")
    .put("keyWindowFocused",focused).put("projectionReady",WiredService.isVideoReady())
    .put("connection",WiredService.currentConnectionId()).put("uptimeMs",SystemClock.elapsedRealtime());
   worker.execute(new Runnable(){public void run(){
    try{record(MainActivity.this,"WHEEL_KEY",details);}catch(Exception ignored){}
   }});
  }catch(Exception ignored){}
 }
 public boolean dispatchKeyEvent(KeyEvent event){
  int code=event.getKeyCode();boolean handled=false;String decision="pass_through";
  if(WiredService.consumeWheelDuplicate(code)){handled=true;decision="duplicate_suppressed";}
  else if(code==KeyEvent.KEYCODE_VOLUME_UP||code==KeyEvent.KEYCODE_VOLUME_DOWN){
   if(event.getAction()==KeyEvent.ACTION_DOWN){WiredService.adjustCarPlayVolume(code==KeyEvent.KEYCODE_VOLUME_UP?android.media.AudioManager.ADJUST_RAISE:android.media.AudioManager.ADJUST_LOWER);decision="volume_adjusted";}else decision="volume_release";
   handled=WiredService.isVideoReady();if(!handled)decision="volume_passthrough";
  }else if(event.getAction()==KeyEvent.ACTION_UP&&event.getRepeatCount()==0){
   handled=WiredService.sendWheelKey(code,"activity_dispatch");decision=handled?"wheel_forwarded":"wheel_unmapped_or_no_session";
  }else if(event.getAction()==KeyEvent.ACTION_DOWN)decision="key_down_observed";
  boolean delivered=handled||super.dispatchKeyEvent(event);
  if(event.getRepeatCount()<=1&&
   (event.getAction()==KeyEvent.ACTION_DOWN||event.getAction()==KeyEvent.ACTION_UP)){
   boolean known=isWheelDiagnosticKey(code);
   try{
    if(known||isProjectedVendorKey(event))record(this,"WHEEL_KEY",new JSONObject()
     .put("keyPath","activity_dispatch").put("keyCandidate",known?"known_control":"vendor_nontext")
     .put("keyCode",code).put("keyScanCode",event.getScanCode()).put("keyAction",event.getAction())
     .put("keyRepeatCount",event.getRepeatCount()).put("keySource",event.getSource()).put("keyFlags",event.getFlags())
     .put("keyDecision",decision).put("keyHandled",delivered).put("keyConsumedByDiPlay",handled)
     .put("keyWindowFocused",hasWindowFocus()).put("projectionReady",WiredService.isVideoReady())
     .put("connection",WiredService.currentConnectionId())
     .put("keyIsSiriCandidate",CarPlayMediaButton.INSTANCE.opensSiri(code)||
      CarPlayMediaButton.INSTANCE.opensSiriWhileCarPlay(code)));
   }catch(Exception ignored){}
  }
  return delivered;
 }
 void lifecycle(String phase){recordProjectionState("PROJECTION_UI",phase);}
 private void recordProjectionState(String type,String phase){
  boolean surfaceValid=isProjectionSurfaceReady();
  boolean progressVisible=connectionProgress!=null&&connectionProgress.getVisibility()==View.VISIBLE;
  boolean blankVisible=videoBlank!=null&&videoBlank.getVisibility()==View.VISIBLE;
  String summary="phase="+phase+" connection="+connectionId+" progressVisible="+progressVisible
   +" blankVisible="+blankVisible+" videoReady="+videoReady+" windowFocused="+hasWindowFocus()
   +" surfaceValid="+surfaceValid+" projectionMode="+projectionMode+" resumed="+resumed
   +" keepSystemBars="+keepSystemBars+" fullscreen="+fullscreenWindow();
  try{record(this,type,new JSONObject().put("phase",phase).put("surfaceValid",surfaceValid)
   .put("videoReady",videoReady).put("diagnosticSummary",summary));}catch(Exception ignored){}
 }
 private boolean waitingForFirstFrame(){return !closed&&uiBuilt&&connecting&&!videoReady;}

 // The service owns readiness. A missed broadcast must not leave the progress layer
 // covering an active Surface until an OEM window redraws the activity.
 private boolean synchronizeVideoReady(String reason){
  if(!waitingForFirstFrame()||!isProjectionSurfaceReady()||!WiredService.isVideoReady(connectionId))return false;
  videoReady=true;
  uiHandler.removeCallbacks(checkProjectionReady);
  setConnectionStage("VIDEO_READY","");
  refreshVideoBlank();
  if(!projectionMode&&operationStatus!=null)operationStatus.setText("CarPlay 已连接，可返回全屏");
  recordProjectionState("PROJECTION_UI_READY",reason);
  requestProjectionRedraw("video_ready");
  return true;
 }
 private final Runnable checkProjectionReady=new Runnable(){public void run(){
  if(resumed&&waitingForFirstFrame()&&!synchronizeVideoReady("state_check")
      &&connectionId.equals(WiredService.currentConnectionId())){
   uiHandler.postDelayed(this,250);
  }
 }};
 private void scheduleProjectionReadyCheck(){
  if(!resumed||!waitingForFirstFrame())return;
  uiHandler.removeCallbacks(checkProjectionReady);
  uiHandler.postDelayed(checkProjectionReady,250);
 }
 private void onProjectionSurfaceAvailable(SurfaceHolder holder){
  if(closed||!resumed||!holder.getSurface().isValid())return;
  WiredService.attachSurface(this,holder.getSurface());
  synchronizeVideoReady("surface_available");
  refreshProjectionTouch();
  if(connectPending)scheduleConnection(0);
 }
 void restoreConnection(){
  String id=WiredService.currentConnectionId();
  if(id.length()==0){
   if(connecting){connecting=false;videoReady=false;setProjectionMode(false);}
   return;
  }
  boolean restored=!connecting||!id.equals(connectionId);
  connectionId=id;
  connecting=true;
  connectPending=false;
  if(restored){
   videoReady=false;
   setConnectionStage("CONNECT_START","");
   setProjectionMode(true);
  }
  ProjectionConfig config=WiredService.currentProjectionConfig();
  if(config!=null)preview.setProjectionConfig(config);
  if(isProjectionSurfaceReady())WiredService.attachSurface(this,preview.getHolder().getSurface(),true);
  synchronizeVideoReady("resume");
  scheduleProjectionReadyCheck();
 }

 boolean isProjectionSurfaceReady(){return preview!=null&&preview.getHolder().getSurface().isValid();}
 void connectPort(){connectPort(0);}
 void connectPort(int benchmarkFps){if(connecting){showOperation("\u6b63\u5728\u8fde\u63a5\uff0c\u8bf7\u5148\u505c\u6b62\u540e\u91cd\u8bd5");return;}if(requestStartedAt==0)requestStartedAt=SystemClock.elapsedRealtime();if(preview==null||!preview.getHolder().getSurface().isValid()){show("\u753b\u9762\u5c1a\u672a\u5c31\u7eea");return;}ProjectionConfig config=ProjectionConfig.detect(this);preview.setProjectionConfig(config);connectionId=UUID.randomUUID().toString();connecting=true;videoReady=false;uiStage="CONNECT_START";if(connectionProgress!=null)connectionProgress.resetForAttempt();setConnectionStage(uiStage,"");setProjectionMode(true);WiredService.attachSurface(this,preview.getHolder().getSurface());try{Intent launch=new Intent(this,WiredService.class).putExtra("connection_id",connectionId).putExtra("request_started_at",requestStartedAt).putExtra("vpn_wait_ms",vpnWaitMs);
  config.writeTo(launch);
  if(benchmarkFps>0)launch.putExtra(WiredService.EXTRA_BENCHMARK_FPS,benchmarkFps);
  if(navigationTrialWideband!=null)launch.putExtra(WiredService.EXTRA_NAVIGATION_WIDEBAND,navigationTrialWideband.booleanValue());
  navigationTrialWideband=null;
  startService(launch);scheduleProjectionReadyCheck();}catch(RuntimeException e){requestStartedAt=0;vpnWaitMs=0;connecting=false;setProjectionMode(false);show("\u65e0\u6cd5\u542f\u52a8\u8fde\u63a5\uff0c\u8bf7\u91cd\u8bd5");}}
 final BroadcastReceiver portStatus=new BroadcastReceiver(){
  @Override public void onReceive(Context context,Intent intent){
   String id=intent.getStringExtra("connection_id");
   if(id==null||id.isEmpty()||!id.equals(connectionId))return;
   String stage=intent.getStringExtra("stage");
   if("VIDEO_READY".equals(stage)){
    synchronizeVideoReady("broadcast");
    return;
   }
   if(!"DISCONNECTED".equals(stage)&&!"STOPPED".equals(stage)&&!"FAILED".equals(stage)){
    if(!videoReady){
     setConnectionStage(stage,intent.getStringExtra("message"));
     scheduleProjectionReadyCheck();
    }
    return;
   }
   setConnectionStage(stage,intent.getStringExtra("message"));
   uiHandler.removeCallbacks(checkProjectionReady);
   requestStartedAt=0;vpnWaitMs=0;connecting=false;videoReady=false;
   setProjectionMode(false);
   if(videoCalibration.connectionEnded(id))return;
   if("FAILED".equals(stage)){
    status.setText("连接未完成");
    String origin=intent.getStringExtra("failure_origin");
    if("usb_mode_switch".equals(origin)){
     connectionId="";
     status.setText("\u0069\u0050\u0068\u006f\u006e\u0065\u0020\u0055\u0053\u0042\u0020\u6a21\u5f0f\u5207\u6362\u5931\u8d25");
     showOperation("\u8bf7\u5728\u95ee\u9898\u53cd\u9988\u4e2d\u63d0\u4ea4\u672c\u6b21\u63a5\u8fde\u65e5\u5fd7\u3002");
    }else if("video_decoder".equals(origin)||"first_video_watchdog".equals(origin)){
     connectionId=""; // Ignore teardown broadcasts for this failed projection.
     showOperation("video_decoder".equals(origin)?"车机画面解码失败，请提交日志。":"已收到投屏数据，等待首帧超时。请提交日志。");
    }else showOperation("请检查 USB 授权和线缆，然后重试或提交日志");
   }else if("DISCONNECTED".equals(stage)){
    status.setText("连接已断开");
    showOperation("重新插入 iPhone 或点击连接");
   }else status.setText("已停止");
  }
 };
 public void onBackPressed(){if(videoCalibration.isActive()){videoCalibration.cancel();return;}if(projectionMode){setProjectionMode(false);return;}if(connecting){setProjectionMode(true);return;}super.onBackPressed();}
 protected void onActivityResult(int r,int code,Intent data){super.onActivityResult(r,code,data);if(r==20||r==21){maintenance=false;AutoUsbService.endMaintenance(this);return;}}
 static JSONArray snapshot(Context c)throws Exception{return DiagnosticLog.snapshot(c);}
 static void acknowledge(Context c,JSONArray rows)throws Exception{DiagnosticLog.acknowledge(c,rows);}
 String asset(String name)throws Exception{BufferedReader r=new BufferedReader(new InputStreamReader(getAssets().open(name),"UTF-8"));try{return r.readLine().trim();}finally{r.close();}}
 String uploadNow()throws Exception{String batchToken=UsbBatchReport.append(this);JSONArray rows=snapshot(MainActivity.this);if(rows.length()==0)return "暂时没有日志。连接或运行后即可提交。";
  JSONArray wireRows=ReportIo.wireRows(rows,asset("token.txt"));JSONObject body=new JSONObject().put("app_version","DiPlay-"+getPackageManager().getPackageInfo(getPackageName(),0).versionName).put("sdk",Build.VERSION.SDK_INT).put("model",Build.MODEL).put("comment","有线CarPlay连接日志").put("events",wireRows);byte[] data=body.toString().getBytes("UTF-8");if(data.length>250000)throw new IOException("Report too large");
  File saved=null;try{File folder=new File(Environment.getExternalStorageDirectory(),"DiPlayCompat");saved=ReportIo.backup(folder,data);}catch(IOException error){record(MainActivity.this,"LOG_EXPORT_FAILED",new JSONObject().put("type",error.getClass().getSimpleName()));}
  HttpURLConnection c=(HttpURLConnection)new URL(asset("server.txt")+"/diagnostics").openConnection();c.setConnectTimeout(10000);c.setReadTimeout(15000);c.setInstanceFollowRedirects(false);c.setRequestMethod("POST");c.setUseCaches(false);c.setRequestProperty("Connection","close");c.setDoOutput(true);c.setFixedLengthStreamingMode(data.length);c.setRequestProperty("Content-Type","application/json; charset=utf-8");c.setRequestProperty("Authorization","Bearer "+asset("token.txt"));NetworkDeadline deadline=new NetworkDeadline(c,45000);try{OutputStream out=c.getOutputStream();out.write(data);out.close();if(c.getResponseCode()!=200)throw new IOException("Upload HTTP "+c.getResponseCode());String id=ReportIo.receipt(c.getInputStream(),wireRows.length());deadline.check();acknowledge(MainActivity.this,rows);UsbBatchReport.acknowledge(this,batchToken);boolean cleared=saved==null||saved.delete();return "提交成功："+id+"\n"+(cleared?"已清理本次已确认日志；并发新日志会保留。":"已确认上传；外部副本清理失败，可手动删除："+saved.getAbsolutePath());}finally{deadline.close();}
 }
 public void onDestroy(){
  closed=true;
  cancelProjectionRedraw();
  videoCalibration.destroy();
  if(frameRateDialog!=null)frameRateDialog.dismiss();
  if(oemWindowDialog!=null)oemWindowDialog.dismiss();
  if(callVolumeDialog!=null)callVolumeDialog.dismiss();
  startupBuilding=false;connectPending=false;
  uiHandler.removeCallbacksAndMessages(null);
  if(projectionTouch!=null)projectionTouch.setEnabled(false);
  if(preview!=null)WiredService.detachSurface(this);
  if(active==this)active=null;
  if(portReceiverRegistered)try{unregisterReceiver(portStatus);}catch(Exception ignored){}
  worker.shutdown();
  super.onDestroy();
 }
}
