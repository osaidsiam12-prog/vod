(() => {
  const CATALOG_URL = "catalog.json";
  const grid = document.getElementById("grid");
  const search = document.getElementById("search");
  const suggestions = document.getElementById("search-suggestions");
  const sortSelect = document.getElementById("sort");
  const status = document.getElementById("library-status");
  const count = document.getElementById("result-count");
  const notice = document.getElementById("notice");
  const dialog = document.getElementById("details");
  const detail = document.getElementById("detail-content");
  let items = [];
  let filter = "all";
  let sortMode = "latest";
  const getFavorites = () => { try { return JSON.parse(localStorage.getItem("riwaq-favorites") || "[]"); } catch { return []; } };
  const isFavorite = item => getFavorites().includes(item.id);
  const setFavorite = (item, value) => { const saved = new Set(getFavorites()); value ? saved.add(item.id) : saved.delete(item.id); localStorage.setItem("riwaq-favorites", JSON.stringify([...saved])); };
  const getPlayCounts = () => { try { return JSON.parse(localStorage.getItem("riwaq-play-counts") || "{}"); } catch { return {}; } };
  const getProgress = () => { try { return JSON.parse(localStorage.getItem("riwaq-playback-progress") || "{}"); } catch { return {}; } };
  const saveProgress = (id, value) => { const all = getProgress(); if (value) all[id] = value; else delete all[id]; localStorage.setItem("riwaq-playback-progress", JSON.stringify(all)); };
  const resumeItems = () => {
    const progress = getProgress();
    return items.filter(x => !!authorizedUrl(x) && progress[x.id] &&
      Number(progress[x.id].position) > 0 &&
      (!Number(progress[x.id].duration) || Number(progress[x.id].position) < Number(progress[x.id].duration)))
      .sort((a,b) => Number(progress[b.id].updatedAt||0) - Number(progress[a.id].updatedAt||0));
  };
  const sortItems = list => { const counts = getPlayCounts(); return [...list].sort((a,b) => { if(sortMode==="popular" && (counts[b.id]||0)!==(counts[a.id]||0)) return (counts[b.id]||0)-(counts[a.id]||0); return String(b.release_date||b.year||"0").localeCompare(String(a.release_date||a.year||"0")) || String(a.title||"").localeCompare(String(b.title||""),"ar"); }); };
  const labels = {movie:"فيلم",series:"مسلسل",episode:"حلقة"};
  const icons = {movie:"✧",series:"◈",episode:"▶"};
  const safe = value => String(value ?? "").replace(/[&<>"']/g, c => ({"&":"&amp;","<":"&lt;",">":"&gt;",'"':"&quot;","'":"&#39;"}[c]));
  const list = value => Array.isArray(value) ? value.join("، ") : (value || "");
  const authorizedUrl = item => {
    if (item.stream_authorized !== true || typeof item.stream_url !== "string") return "";
    try { const u = new URL(item.stream_url); return ["https:","http:"].includes(u.protocol) ? u.href : ""; } catch { return ""; }
  };
  function render() {
    const q = search.value.trim().toLocaleLowerCase("ar");
    const sourceItems = filter === "continue" ? resumeItems() : items;
    const shown = (filter === "continue" ? sourceItems : sortItems(sourceItems)).filter(x => (filter === "all" || filter === "continue" || (filter === "favorites" ? isFavorite(x) : x.type === filter)) &&
      [x.title,x.original_title,list(x.genres),list(x.country)].join(" ").toLocaleLowerCase("ar").includes(q));
    count.textContent = shown.length + " عمل";
    if (!shown.length) { grid.innerHTML = '<div class="empty">لا توجد نتائج مطابقة. جرّب كلمة بحث أخرى.</div>'; return; }
    grid.innerHTML = shown.map(x => {
      const ready = !!authorizedUrl(x);
      const progress = getProgress()[x.id];
      const resumeLabel = progress && progress.position > 0 ? ' • متابعة ' + Math.floor(progress.position/60) + ':' + String(Math.floor(progress.position%60)).padStart(2,'0') : '';
      return '<article class="item" tabindex="0" role="button" data-id="'+safe(x.id)+'" aria-label="تفاصيل '+safe(x.title)+'">'+
        '<div class="poster"><span class="poster-type">'+(labels[x.type]||"عمل")+'</span><span class="poster-symbol">'+(icons[x.type]||"✧")+'</span></div>'+
        '<div class="item-body"><h3 class="item-title">'+safe(x.title)+'</h3><div class="item-meta"><span>'+(x.year||"—")+'</span><span>'+safe(list(x.genres).split("، ").slice(0,2).join(" • "))+'</span></div>'+
        '<div class="item-foot"><span class="status '+(ready?"ready":"pending")+'">'+(ready?"● متاح للتشغيل":"○ بيانات تعريفية")+safe(resumeLabel)+'</span><span>التفاصيل ←</span></div></div></article>';
    }).join("");
    grid.querySelectorAll(".item").forEach(el => {
      const open = () => showDetails(el.dataset.id);
      el.addEventListener("click",open);
      el.addEventListener("keydown",e=>{if(e.key==="Enter"||e.key===" "){e.preventDefault();open();}});
    });
  }
  function showDetails(id) {
    const x = items.find(v=>v.id===id); if(!x) return;
    const url = authorizedUrl(x);
    const source = typeof x.source_page_url==="string" && /^https?:\/\//i.test(x.source_page_url) ? x.source_page_url : "";
    detail.innerHTML = '<p class="eyebrow">'+safe(labels[x.type]||"عمل")+'</p><h2 class="detail-title">'+safe(x.title)+'</h2>'+
      '<p class="detail-synopsis">'+safe(x.synopsis||"لا يتوفر ملخص لهذا العمل بعد.")+'</p>'+
      '<div class="detail-meta">العنوان الأصلي: '+safe(x.original_title||"—")+'<br>السنة: '+safe(x.year||"—")+'<br>التصنيف: '+safe(list(x.genres)||"—")+'<br>البلد: '+safe(list(x.country)||"—")+'<br>الصوت: '+safe(list(x.audio_language)||"غير محدد")+'<br>الترجمة: '+safe(list(x.subtitle_language)||"غير محددة")+'<br>حالة الترجمة: '+safe(x.subtitle_status||"غير معروفة")+'</div>'+
      '<button class="watchlist-button" id="toggle-favorite">'+(isFavorite(x)?'♥ إزالة من قائمتي':'♡ إضافة إلى قائمتي')+'</button>' +
      (source?'<a class="source-link" href="'+safe(source)+'" target="_blank" rel="noopener noreferrer">صفحة المصدر ↗</a>':"")+
      (url?'<div class="video-box"><video controls playsinline preload="metadata" src="'+safe(url)+'"></video><p>هذا الرابط معلّم في الكتالوج على أنه مصرح به. نجاح التشغيل يعتمد على دعم المتصفح والخادم.</p></div>':'<p class="notice">هذا العمل موجود في المكتبة كبيانات تعريفية فقط. لا يوجد حالياً رابط تشغيل مصرح به، لذلك لن نعرض زر مشاهدة وهمياً.</p>');
    dialog.showModal();
    detail.querySelector("#toggle-favorite").addEventListener("click",()=>{setFavorite(x,!isFavorite(x));showDetails(id);render();});
    const video = detail.querySelector("video");
    if(video) {
      let counted = false;
      let lastSavedAt = 0;
      const saved = getProgress()[x.id];
      if(saved && Number(saved.position) > 0) {
        video.addEventListener("loadedmetadata", () => {
          if (Number.isFinite(video.duration) && saved.position < video.duration) video.currentTime = saved.position;
          else saveProgress(x.id, null);
        }, {once:true});
      }
      video.addEventListener("play",()=>{
        if (!counted) { const counts=getPlayCounts(); counts[x.id]=(counts[x.id]||0)+1; localStorage.setItem("riwaq-play-counts",JSON.stringify(counts)); counted=true; }
      });
      const persist = () => {
        if (!Number.isFinite(video.currentTime) || !Number.isFinite(video.duration) ||
            video.currentTime <= 0 || video.duration <= 0 || video.currentTime >= video.duration) return;
        saveProgress(x.id, {position:video.currentTime,duration:video.duration,updatedAt:Date.now()});
      };
      video.addEventListener("timeupdate",()=>{ if(Date.now()-lastSavedAt>=5000){persist();lastSavedAt=Date.now();} });
      video.addEventListener("pause",persist);
      video.addEventListener("ended",()=>saveProgress(x.id,null));
      video.addEventListener("error",()=>{ /* Keep the last verified playback position. */ });
    }
  }
  const temporaryForm = document.getElementById("temporary-stream-form");
  const temporaryUrl = document.getElementById("temporary-stream-url");
  const temporaryStatus = document.getElementById("temporary-stream-status");
  const temporaryPlayer = document.getElementById("temporary-stream-player");
  temporaryForm.addEventListener("submit", event => {
    event.preventDefault();
    let parsed;
    try { parsed = new URL(temporaryUrl.value.trim()); } catch {
      temporaryStatus.textContent = "الرابط غير صالح.";
      return;
    }
    if (!["https:","http:"].includes(parsed.protocol) || !/\\.m3u8(?:$|\\?)/i.test(parsed.pathname + parsed.search)) {
      temporaryStatus.textContent = "أدخل رابط HLS بصيغة m3u8 عبر HTTP أو HTTPS.";
      return;
    }
    temporaryPlayer.innerHTML = "";
    const video = document.createElement("video");
    video.controls = true;
    video.playsInline = true;
    video.preload = "metadata";
    video.setAttribute("aria-label","مشغل البث المؤقت");
    video.src = parsed.href;
    temporaryPlayer.appendChild(video);
    temporaryPlayer.hidden = false;
    temporaryStatus.textContent = video.canPlayType("application/vnd.apple.mpegurl")
      ? "تم تحميل الرابط. اضغط تشغيل؛ دعم HLS يعتمد على المتصفح والخادم."
      : "تم تحميل الرابط. قد لا يدعم هذا المتصفح HLS مباشرة؛ إذا لم يبدأ التشغيل فسنحتاج مشغل HLS متوافقاً.";
    video.addEventListener("error", () => {
      temporaryStatus.textContent = "تعذر تشغيل البث في هذا المتصفح. قد يكون السبب انتهاء الرمز أو قيود CORS أو عدم دعم HLS.";
    }, {once:true});
  });
  document.getElementById("close-details").addEventListener("click",()=>dialog.close());
  dialog.addEventListener("click",e=>{if(e.target===dialog)dialog.close();});
  search.addEventListener("input",render);
  sortSelect.addEventListener("change",()=>{sortMode=sortSelect.value;render();});
  document.querySelectorAll(".filter").forEach(btn=>btn.addEventListener("click",()=>{
    filter=btn.dataset.filter;
    document.querySelectorAll(".filter").forEach(b=>b.classList.toggle("active",b===btn));
    render();
  }));
  async function loadCatalogData() {
    const cloud = window.RIWAQ_CLOUD || {};
    if (cloud.supabaseUrl && cloud.supabaseAnonKey) {
      const endpoint = cloud.supabaseUrl.replace(/\/$/, "") + "/rest/v1/published_catalog?select=data";
      const response = await fetch(endpoint, {cache:"no-store", headers:{
        apikey:cloud.supabaseAnonKey,
        Authorization:"Bearer " + cloud.supabaseAnonKey
      }});
      if (!response.ok) throw new Error("Supabase HTTP " + response.status);
      const rows = await response.json();
      if (!Array.isArray(rows)) throw new Error("صيغة Supabase غير صحيحة");
      if (!rows.length) throw new Error("Supabase catalog is empty; use static fallback");
      return {items:rows.map(row=>row && row.data).filter(Boolean), source:"cloud"};
    }
    const response = await fetch(CATALOG_URL,{cache:"no-store"});
    if(!response.ok) throw new Error("HTTP "+response.status);
    const data = await response.json();
    if(!data || !Array.isArray(data.items)) throw new Error("صيغة الكتالوج غير صحيحة");
    return {items:data.items, source:"static"};
  }
  async function init() {
    try {
      let result;
      try {
        result = await loadCatalogData();
      } catch (cloudError) {
        const cloud = window.RIWAQ_CLOUD || {};
        if (!cloud.supabaseUrl || !cloud.supabaseAnonKey) throw cloudError;
        console.warn("Supabase catalog unavailable; trying static fallback:", cloudError);
        const response = await fetch(CATALOG_URL,{cache:"no-store"});
        if(!response.ok) throw new Error("Supabase and static catalog unavailable");
        const data = await response.json();
        if(!data || !Array.isArray(data.items)) throw new Error("صيغة الكتالوج غير صحيحة");
        result = {items:data.items, source:"fallback"};
      }
      items = result.items.filter(x=>x && typeof x.id==="string" && typeof x.title==="string");
      suggestions.innerHTML = [...new Set(items.flatMap(x=>[x.title,x.original_title]).filter(Boolean))].map(value=>"<option value=\""+safe(value)+"\">").join("");
      status.textContent = result.source === "cloud" ? "المكتبة متصلة بالسحابة" : "المكتبة متصلة";
      notice.hidden = false;
      notice.textContent = "تنبيه: ظهور العمل في المكتبة لا يعني توفر بث. روابط التشغيل لا تظهر إلا إذا كان stream_authorized = true.";
      render();
    } catch (error) {
      status.textContent = "تعذر تحميل المكتبة";
      grid.innerHTML = '<div class="empty">تعذر تحميل المكتبة. تحقق من إعداد cloud-config.js أو استضافة catalog.json عبر HTTPS.</div>';
      console.error("Catalog load failed:",error);
    }
  }
  if("serviceWorker" in navigator && location.protocol.startsWith("http")) {
    window.addEventListener("load",()=>navigator.serviceWorker.register("./sw.js").catch(()=>{}));
  }
  init();
})();
