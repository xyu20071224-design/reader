package com.linguareader.desktop

import org.json.JSONObject

/** Desktop-only legacy page fallback. The shared bootstrap and its semantic-locus rules remain unchanged. */
internal fun desktopLegacyPageRestoreScript(initialPage: Int, token: String, hasLocus: Boolean): String {
    if (initialPage <= 0 || hasLocus) return ""
    return """
        let legacyScheduled=false, legacyMeasured=false, legacyFrames=0, legacyStable=0, legacyStamp='';
        function legacyOwnsDocument(){return window.ReaderBridge&&window.ReaderBridge.__documentToken===${JSONObject.quote(token)};}
        function legacyResourcesReady(){
          return window.__linguaReaderInstalled&&window.__lrDesktopMetricsReady&&document.readyState==='complete'&&
            (!document.fonts||document.fonts.status==='loaded')&&Array.from(document.images||[]).every(image=>image.complete);
        }
        function legacyStep(){
          if(!restorePending||!legacyOwnsDocument()||!legacyResourcesReady()){legacyScheduled=false;return;}
          if(!legacyMeasured){
            legacyMeasured=true;
            if(window.lrSyncPage)window.lrSyncPage();
            requestAnimationFrame(legacyStep);return;
          }
          const count=Number(window.__lrDesktopPageCount), scroller=document.getElementById('lr-scroller');
          if(!Number.isInteger(count)||count<1||!scroller){legacyScheduled=false;return;}
          // The original target still exists: normal bootstrap/onReady retains responsibility for restoring it.
          if(count>$initialPage){legacyScheduled=false;return;}
          const stamp=[count,window.innerWidth,window.innerHeight,scroller.scrollWidth,scroller.scrollHeight,
            scroller.clientWidth,scroller.clientHeight].join('|');
          legacyStable=stamp===legacyStamp?legacyStable+1:1;legacyStamp=stamp;legacyFrames++;
          if(legacyStable>=3){
            const target=count-1;
            window.__lrDesktopLegacyRestoreSettled=true;
            restorePending=false;legacyScheduled=false;
            window.lrSetPage(target,false);
            return;
          }
          if(legacyFrames>=120){
            legacyScheduled=false;
            window.__lrDesktopLegacyRestoreError='布局仍变化，保留原进度，请稍后重试';
            return;
          }
          requestAnimationFrame(legacyStep);
        }
        function startLegacyRestore(){
          if(legacyScheduled||!restorePending||!legacyOwnsDocument()||!legacyResourcesReady())return;
          legacyScheduled=true;legacyMeasured=false;legacyFrames=0;legacyStable=0;legacyStamp='';
          requestAnimationFrame(legacyStep);
        }
        window.ReaderBridge.__startLegacyRestore=startLegacyRestore;
        window.addEventListener('load',startLegacyRestore);
        window.addEventListener('resize',startLegacyRestore);
        if(document.fonts&&document.fonts.ready)document.fonts.ready.then(startLegacyRestore);
        if(document.fonts&&document.fonts.addEventListener)document.fonts.addEventListener('loadingdone',startLegacyRestore);
        Array.from(document.images||[]).filter(image=>!image.complete).forEach(image=>{
          image.addEventListener('load',startLegacyRestore,{once:true});
          image.addEventListener('error',startLegacyRestore,{once:true});
        });
    """.trimIndent()
}
