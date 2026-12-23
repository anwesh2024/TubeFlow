(() => {
  const isNative = typeof window.TubeFlowNative !== 'undefined';

  const PRESETS = [
    { id: '4k', res: '4K UHD', tag: '2160p MP4', audio: false },
    { id: '2k', res: '2K QHD', tag: '1440p MP4', audio: false },
    { id: '1080p', res: '1080p', tag: 'Full HD', audio: false },
    { id: '720p', res: '720p', tag: 'HD MP4', audio: false },
    { id: '480p', res: '480p', tag: 'SD MP4', audio: false },
    { id: '360p', res: '360p', tag: 'Data Saver', audio: false },
    { id: 'mp3_320', res: '320k', tag: 'MP3 Studio', audio: true },
    { id: 'mp3_192', res: '192k', tag: 'MP3 High', audio: true },
    { id: 'mp3_128', res: '128k', tag: 'MP3 Lite', audio: true },
  ];

  const I18N = {
    bn: {
      heroTitle: 'YouTube 4K ও MP3 ডাউনলোডার',
      heroSub: 'লিঙ্ক পেস্ট করুন অথবা সরাসরি অ্যাপের ভেতরেই YouTube চালিয়ে ভিডিও দেখুন ও ডাউনলোড করুন।',
      fetchBtn: 'ডাউনলোড',
      openYtBtn: 'YouTube ব্রাউজার ও প্লেয়ার খুলুন',
      feat4kTitle: '4K UHD ভিডিও',
      feat4kDesc: '2160p থেকে 360p MP4',
      featMp3Title: 'HD অডিও MP3',
      featMp3Desc: '320k • কভার আর্টসহ',
      featSdTitle: 'ফোন বা SD কার্ড',
      featAccTitle: 'YouTube আপডেট',
      notConnected: 'লগইন করা নেই',
      connectedCookies: 'কুকি যুক্ত আছে',
      ytActiveHint: 'YouTube চালু আছে',
      closeBtn: 'বন্ধ করুন',
      feedTitle: 'YouTube আপডেট',
      refreshBtn: 'রিফ্রেশ',
      feedRssTitle: 'চ্যানেল আপডেট ফিড (লগইন ছাড়াই)',
      feedRssSub: 'যেকোনো চ্যানেলের নাম বা লিংক যোগ করুন অথবা Settings থেকে Gmail কুকি যুক্ত করুন।',
      feedSyncedTitle: 'YouTube অ্যাকাউন্ট সিঙ্কড',
      feedSyncedSub: 'আপনার সাবস্ক্রাইব করা চ্যানেলের সর্বশেষ ভিডিও দেখাচ্ছে।',
      connectBtn: 'যুক্ত করুন',
      addBtn: 'যোগ',
      emptyFeed: 'এখনো কোনো আপডেট নেই। চ্যানেল যোগ করুন অথবা রিফ্রেশ করুন।',
      downloadsTitle: 'ডাউনলোড তালিকা',
      filterAll: 'সব',
      filterActive: 'চলমান',
      filterDone: 'সম্পন্ন',
      emptyDownloads: 'এখনো কোনো ডাউনলোড শুরু হয়নি।',
      settingsTitle: 'সেটিংস',
      storageTitle: 'ডাউনলোড ফোল্ডার (Phone / SD Card)',
      chooseFolderBtn: 'ফোল্ডার সিলেক্ট করুন',
      resetBtn: 'ডিফল্ট',
      accountTitle: 'YouTube / Gmail অ্যাকাউন্ট',
      cookieNote: 'Google সরাসরি অ্যাপের WebView-এ লগইন ব্লক করে। সবচেয়ে সহজ উপায়: Chrome ব্রাউজারে লগইন করে কুকি ইমপোর্ট করুন — এতে সাবস্ক্রিপশন ফিড ও প্রাইভেট/বয়স-সীমাবদ্ধ ভিডিও ডাউনলোড চলবে।',
      openBrowserLogin: 'ব্রাউজারে লগইন',
      importCookiesBtn: 'কুকি যুক্ত করুন',
      logoutBtn: 'মুছুন',
      langTitle: 'অ্যাপের ভাষা / Language',
      langSub: 'বাংলা এবং English এর মধ্যে পরিবর্তন করুন',
      defaultQualTitle: 'ডিফল্ট কোয়ালিটি',
      defaultQualSub: 'ডাউনলোড শুরুতে প্রি-সিলেক্টেড থাকবে',
      concurrentShortLabel: 'একসাথে ডাউনলোড',
      concurrentTitle: 'একসাথে সর্বোচ্চ ডাউনলোড',
      concurrentSub: 'বাকি ফাইলগুলো অটো কিউতে অপেক্ষা করবে',
      videoThreadsTitle: 'ভিডিও স্পিড কানেকশন',
      videoThreadsSub: 'YouTube স্লো লিমিট এড়াতে (ডিফল্ট 3)',
      audioThreadsTitle: 'অডিও স্পিড কানেকশন',
      audioThreadsSub: 'দ্রুত অডিও ডাউনলোডের জন্য (ডিফল্ট 2)',
      runningWord: 'চলমান',
      queuedWord: 'অপেক্ষায়',
      engineTitle: 'yt-dlp ও FFmpeg ইঞ্জিন',
      updateEngineBtn: 'yt-dlp আপডেট করুন',
      navYouTube: 'YouTube',
      navFeed: 'আপডেট',
      navDownloads: 'ডাউনলোড',
      navSettings: 'সেটিংস',
      videoQualLabel: 'ভিডিও কোয়ালিটি (MP4)',
      audioQualLabel: 'শুধু অডিও (MP3)',
      cancelBtn: 'বাতিল',
      startDownloadBtn: 'ডাউনলোড শুরু করুন',
      cookieModalTitle: 'YouTube কুকি যুক্ত করুন',
      pickFileBtn: 'ফাইল সিলেক্ট',
      saveBtn: 'সেভ করুন',
      openBtn: 'চালান',
      shareBtn: 'শেয়ার',
      retryBtn: 'আবার চেষ্টা',
      pauseBtn: 'বিরতি',
      resumeBtn: 'চালু করুন',
      deleteBtn: 'মুছুন',
      watchBtn: 'দেখুন',
      engineReady: 'প্রস্তুত',
      engineInit: 'লোড হচ্ছে...',
      engineErr: 'ইঞ্জিন ত্রুটি',
      cookieSteps: [
        'Chrome/Kiwi/Firefox ব্রাউজারে আপনার Gmail দিয়ে YouTube লগইন করুন।',
        '<strong>Get cookies.txt LOCALLY</strong> বা <strong>Cookie-Editor</strong> দিয়ে cookies.txt বা JSON কপি/এক্সপোর্ট করুন।',
        'নিচে পেস্ট করুন অথবা ফাইল সিলেক্ট করুন। কুকি আপনার ফোনেই এনক্রিপ্ট করে সেভ থাকবে।'
      ]
    },
    en: {
      heroTitle: 'YouTube 4K & MP3 Downloader',
      heroSub: 'Paste any link or browse and watch YouTube right inside the app with instant downloads.',
      fetchBtn: 'Download',
      openYtBtn: 'Open YouTube Browser & Player',
      feat4kTitle: '4K UHD Video',
      feat4kDesc: '2160p down to 360p MP4',
      featMp3Title: 'HD Audio MP3',
      featMp3Desc: '320k • Cover art & tags',
      featSdTitle: 'Phone or SD Card',
      featAccTitle: 'YouTube Updates',
      notConnected: 'Not connected',
      connectedCookies: 'Cookies connected',
      ytActiveHint: 'YouTube player active',
      closeBtn: 'Close',
      feedTitle: 'YouTube Updates',
      refreshBtn: 'Refresh',
      feedRssTitle: 'Channel Updates (No Login)',
      feedRssSub: 'Add any channel handle/URL below or import Gmail cookies in Settings for subscriptions.',
      feedSyncedTitle: 'YouTube Account Synced',
      feedSyncedSub: 'Showing latest uploads from your subscribed channels.',
      connectBtn: 'Connect',
      addBtn: 'Add',
      emptyFeed: 'No updates yet. Add a channel or tap Refresh.',
      downloadsTitle: 'Downloads',
      filterAll: 'All',
      filterActive: 'Active',
      filterDone: 'Done',
      emptyDownloads: 'No downloads started yet.',
      settingsTitle: 'Settings',
      storageTitle: 'Download Folder (Phone / SD Card)',
      chooseFolderBtn: 'Choose Folder',
      resetBtn: 'Default',
      accountTitle: 'YouTube / Gmail Account',
      cookieNote: 'Google blocks sign-in inside embedded WebViews. Easiest fix: sign in via Chrome and import cookies here for your Subscriptions feed and restricted videos.',
      openBrowserLogin: 'Browser Login',
      importCookiesBtn: 'Import Cookies',
      logoutBtn: 'Clear',
      langTitle: 'App Language / ভাষা',
      langSub: 'Switch between Bengali and English',
      defaultQualTitle: 'Default Quality',
      defaultQualSub: 'Pre-selected when opening download sheet',
      concurrentShortLabel: 'Simultaneous',
      concurrentTitle: 'Max Simultaneous Downloads',
      concurrentSub: 'Extra files wait automatically in queue',
      videoThreadsTitle: 'Video Speed Connections',
      videoThreadsSub: 'Bypass YouTube throttle (default 3)',
      audioThreadsTitle: 'Audio Speed Connections',
      audioThreadsSub: 'Faster audio download (default 2)',
      runningWord: 'active',
      queuedWord: 'queued',
      engineTitle: 'Hybrid Fast + yt-dlp Engine',
      updateEngineBtn: 'Update yt-dlp',
      navYouTube: 'YouTube',
      navFeed: 'Updates',
      navDownloads: 'Downloads',
      navSettings: 'Settings',
      videoQualLabel: 'Video Quality (MP4)',
      audioQualLabel: 'Audio Only (MP3)',
      cancelBtn: 'Cancel',
      startDownloadBtn: 'Start Download',
      cookieModalTitle: 'Import YouTube Cookies',
      pickFileBtn: 'Pick File',
      saveBtn: 'Save',
      openBtn: 'Play',
      shareBtn: 'Share',
      retryBtn: 'Retry',
      pauseBtn: 'Pause',
      resumeBtn: 'Resume',
      deleteBtn: 'Delete',
      watchBtn: 'Watch',
      engineReady: 'Ready',
      engineInit: 'Warming up...',
      engineErr: 'Engine Error',
      cookieSteps: [
        'Sign in to YouTube with your Gmail account in Chrome/Kiwi/Firefox.',
        'Export cookies using <strong>Get cookies.txt LOCALLY</strong> or <strong>Cookie-Editor</strong>.',
        'Paste below or pick the file. Cookies stay encrypted locally on your device.'
      ]
    }
  };

  const state = {
    lang: 'bn',
    defaultQuality: '1080p',
    maxConcurrent: 2,
    videoThreads: 3,
    audioThreads: 2,
    activeTab: 'youtube',
    ytBrowserOpen: false,
    downloadFilter: 'all',
    storage: { label: 'Internal Storage / Download / TubeFlow', isCustom: false, isSdCard: false },
    cookies: { connected: false, cookieCount: 0 },
    engineState: 'READY',
    downloads: [],
    channels: [],
    feeds: [],
    accountSynced: false,
    sheetVideo: { url: '', title: '', channel: '', thumbnail: '' },
    selectedPreset: '1080p',
    pendingCallbacks: {}
  };

  const $ = (id) => document.getElementById(id);

  function t(key) {
    return (I18N[state.lang] && I18N[state.lang][key]) || I18N.en[key] || key;
  }

  function applyLanguage() {
    document.documentElement.lang = state.lang;
    $('langToggle').textContent = state.lang === 'bn' ? 'EN' : 'বাং';
    $('segBn').classList.toggle('active', state.lang === 'bn');
    $('segEn').classList.toggle('active', state.lang === 'en');

    document.querySelectorAll('[data-i18n]').forEach((el) => {
      const k = el.getAttribute('data-i18n');
      if (I18N[state.lang][k]) el.textContent = I18N[state.lang][k];
    });
    document.querySelectorAll('[data-i18n-list]').forEach((el) => {
      const k = el.getAttribute('data-i18n-list');
      const items = I18N[state.lang][k];
      if (Array.isArray(items)) {
        el.innerHTML = items.map((s) => `<li>${s}</li>`).join('');
      }
    });

    renderEnginePill();
    renderStorageAndAccount();
    renderDownloads();
    renderFeeds();
  }

  function renderEnginePill() {
    const pill = $('enginePill');
    const txt = $('engineText');
    pill.classList.remove('busy', 'err');
    if (state.engineState === 'INITIALIZING') {
      pill.classList.add('busy');
      txt.textContent = t('engineInit');
    } else if (state.engineState === 'ERROR') {
      pill.classList.add('err');
      txt.textContent = t('engineErr');
    } else {
      txt.textContent = t('engineReady');
    }
  }

  function renderStorageAndAccount() {
    $('storagePathLabel').textContent = state.storage.label;
    $('quickStorageLabel').textContent = state.storage.label.replace('Internal Storage / ', '');

    if (state.cookies.connected) {
      const lbl = `${t('connectedCookies')} (${state.cookies.cookieCount})`;
      $('accountStatusText').textContent = lbl;
      $('quickAccountLabel').textContent = t('connectedCookies');
      $('clearCookiesBtn').classList.remove('hidden');
      $('feedStatusTitle').textContent = t('feedSyncedTitle');
      $('feedStatusSub').textContent = t('feedSyncedSub');
    } else {
      $('accountStatusText').textContent = t('notConnected');
      $('quickAccountLabel').textContent = t('notConnected');
      $('clearCookiesBtn').classList.add('hidden');
      $('feedStatusTitle').textContent = t('feedRssTitle');
      $('feedStatusSub').textContent = t('feedRssSub');
    }
  }

  function renderQualityGrids() {
    const sizes = state.sheetVideo.presetSizes || {};
    const avail = state.sheetVideo.presetAvailable || {};
    const isLoadingSizes = state.sheetVideo.loadingSizes;

    const buildTile = (p) => {
      const hasAvailInfo = Object.prototype.hasOwnProperty.call(avail, p.id);
      const isAvail = !hasAvailInfo || avail[p.id] !== false;
      const sizeText = !isAvail
        ? 'N/A'
        : (sizes[p.id] || (isLoadingSizes ? '...' : ''));
      return `
      <button type="button" class="q-tile ${state.selectedPreset === p.id ? 'selected' : ''} ${!isAvail ? 'unavailable' : ''}" data-preset="${p.id}" ${!isAvail ? 'disabled' : ''}>
        <div class="q-res">${p.res}</div>
        <div class="q-tag">${p.tag}</div>
        ${sizeText ? `<div class="q-size ${!isAvail ? 'na' : ''}">${escapeHtml(sizeText)}</div>` : ''}
      </button>`;
    };

    $('videoQualityGrid').innerHTML = PRESETS.filter((p) => !p.audio).map(buildTile).join('');
    $('audioQualityGrid').innerHTML = PRESETS.filter((p) => p.audio).map(buildTile).join('');

    document.querySelectorAll('.q-tile:not([disabled])').forEach((btn) => {
      btn.addEventListener('click', () => {
        state.selectedPreset = btn.getAttribute('data-preset');
        renderQualityGrids();
      });
    });
  }

  function switchTab(tab, ytUrl = '') {
    state.activeTab = tab;
    document.querySelectorAll('.tab-view').forEach((v) => v.classList.remove('active'));
    $(`view-${tab}`).classList.add('active');
    document.querySelectorAll('.nav-item').forEach((n) => n.classList.toggle('active', n.dataset.tab === tab));

    if (tab === 'youtube' && state.ytBrowserOpen) {
      nativeSetYt(true, ytUrl);
    } else {
      nativeSetYt(false, '');
    }
    if (tab === 'feed' && state.feeds.length === 0 && isNative) {
      window.TubeFlowNative.fetchFeeds();
    }
  }

  function nativeSetYt(visible, url) {
    if (isNative) window.TubeFlowNative.setYouTubeMode(visible, url || '');
  }

  function setOverlay(open) {
    if (isNative) window.TubeFlowNative.setOverlayOpen(open);
  }

  function openQualitySheet(url, preTitle = '', preThumb = '', preChannel = '') {
    if (!url || !url.trim()) {
      showToast(state.lang === 'bn' ? 'একটি YouTube লিঙ্ক দিন' : 'Please enter a YouTube URL');
      return;
    }
    const cleanUrl = url.trim();
    state.selectedPreset = state.defaultQuality || '1080p';
    state.sheetVideo = {
      url: cleanUrl,
      title: preTitle || (state.lang === 'bn' ? 'ভিডিও তথ্য আনা হচ্ছে...' : 'Fetching video details...'),
      thumbnail: preThumb || guessThumb(cleanUrl),
      channel: preChannel || 'YouTube',
      presetSizes: {},
      presetAvailable: {},
      loadingSizes: true
    };
    $('sheetTitle').textContent = state.sheetVideo.title;
    $('sheetChannel').textContent = state.sheetVideo.channel;
    $('sheetThumb').src = state.sheetVideo.thumbnail;
    renderQualityGrids();
    setOverlay(true);
    $('qualityModal').classList.remove('hidden');

    if (isNative) {
      const cbId = `cb_${Date.now()}`;
      state.pendingCallbacks[cbId] = (info) => {
        if (info.ok) {
          const avail = info.presetAvailable || {};
          if (avail[state.selectedPreset] === false) {
            const firstOk = PRESETS.find((p) => !p.audio && avail[p.id] !== false);
            if (firstOk) state.selectedPreset = firstOk.id;
          }
          state.sheetVideo = {
            url: info.url,
            title: info.title || state.sheetVideo.title,
            thumbnail: info.thumbnail || state.sheetVideo.thumbnail,
            channel: info.channel || 'YouTube',
            presetSizes: info.presetSizes || {},
            presetAvailable: avail,
            loadingSizes: false
          };
          $('sheetTitle').textContent = state.sheetVideo.title;
          $('sheetChannel').textContent = `${state.sheetVideo.channel} • Max ${info.maxHeight}p`;
          if (state.sheetVideo.thumbnail) $('sheetThumb').src = state.sheetVideo.thumbnail;
          renderQualityGrids();
        } else {
          state.sheetVideo.loadingSizes = false;
          renderQualityGrids();
        }
      };
      window.TubeFlowNative.fetchVideoInfo(cleanUrl, cbId);
    } else {
      setTimeout(() => {
        if (state.sheetVideo.url === cleanUrl) {
          state.sheetVideo.title = 'COSTA RICA IN 4K 60fps HDR (Ultra HD)';
          state.sheetVideo.channel = 'YouTube • Max 2160p';
          state.sheetVideo.presetSizes = {
            '4k': '1.42 GB',
            '2k': '680 MB',
            '1080p': '242 MB',
            '720p': '128 MB',
            '480p': '64.5 MB',
            '360p': '34.2 MB',
            'mp3_320': '~12.4 MB',
            'mp3_192': '~7.4 MB',
            'mp3_128': '~5.0 MB'
          };
          state.sheetVideo.presetAvailable = {
            '4k': true, '2k': true, '1080p': true, '720p': true, '480p': true, '360p': true,
            'mp3_320': true, 'mp3_192': true, 'mp3_128': true
          };
          state.sheetVideo.loadingSizes = false;
          $('sheetTitle').textContent = state.sheetVideo.title;
          $('sheetChannel').textContent = state.sheetVideo.channel;
          renderQualityGrids();
        }
      }, 150);
    }
  }

  function closeQualitySheet() {
    $('qualityModal').classList.add('hidden');
    setOverlay(false);
  }

  function openCookieModal() {
    setOverlay(true);
    $('cookieModal').classList.remove('hidden');
  }

  function closeCookieModal() {
    $('cookieModal').classList.add('hidden');
    setOverlay(false);
  }

  let lastListSig = '';
  const cardMap = new Map();
  const dirtyDownloadIds = new Set();
  let patchRafPending = false;
  let forceFullDownloadRender = false;

  function computeMetrics(d) {
    const sizeMetric = (d.downloadedSize && d.totalSize && d.state !== 'COMPLETED')
      ? `📦 ${d.downloadedSize} / ${d.totalSize}`
      : (d.totalSize ? `📦 ${d.totalSize}` : (d.downloadedSize ? `📦 ${d.downloadedSize}` : ''));
    return [
      d.speed ? `⚡ ${d.speed}` : '',
      sizeMetric,
      d.eta ? `⏱ ETA ${d.eta}` : ''
    ].filter(Boolean).join('  •  ');
  }

  function renderConcurrencyControls() {
    const runningCount = state.downloads.filter((d) =>
      ['FETCHING', 'DOWNLOADING', 'MERGING', 'SAVING'].includes(d.state)
    ).length;
    const queuedCount = state.downloads.filter((d) => d.state === 'QUEUED').length;
    const activeCount = runningCount + queuedCount + state.downloads.filter((d) => d.state === 'PAUSED').length;

    const badge = $('activeBadge');
    if (badge) {
      badge.textContent = activeCount;
      badge.classList.toggle('hidden', activeCount === 0);
    }

    const summary = $('concurrentSummary');
    if (summary) {
      if (runningCount === 0 && queuedCount === 0) {
        summary.textContent = `Max ${state.maxConcurrent}`;
      } else {
        const parts = [`${runningCount} ${t('runningWord')}`];
        if (queuedCount > 0) parts.push(`${queuedCount} ${t('queuedWord')}`);
        summary.textContent = parts.join(' • ');
      }
    }

    document.querySelectorAll('.limit-pill[data-limit]').forEach((btn) => {
      btn.classList.toggle('active', Number(btn.dataset.limit) === Number(state.maxConcurrent));
    });
    const sel = $('maxConcurrentSelect');
    if (sel && String(sel.value) !== String(state.maxConcurrent)) {
      sel.value = String(state.maxConcurrent);
    }
  }

  function scheduleDownloadUpdate(taskId = null) {
    if (taskId) dirtyDownloadIds.add(taskId);
    else forceFullDownloadRender = true;
    if (patchRafPending) return;
    patchRafPending = true;
    requestAnimationFrame(() => {
      patchRafPending = false;
      flushDownloadUpdates();
    });
  }

  function getFilteredDownloads() {
    return state.downloads.filter((d) => {
      if (state.downloadFilter === 'active') {
        return ['QUEUED', 'FETCHING', 'DOWNLOADING', 'PAUSED', 'MERGING', 'SAVING'].includes(d.state);
      }
      if (state.downloadFilter === 'done') return d.state === 'COMPLETED';
      return true;
    });
  }

  function patchCardInPlace(card, d) {
    const pct = Math.max(0, Math.min(100, Number(d.progress || 0)));
    const pctText = `${pct.toFixed(pct >= 100 || pct === 0 ? 0 : 1)}%`;

    const titleEl = card.querySelector('.dl-title');
    if (titleEl && titleEl.textContent !== (d.title || '')) titleEl.textContent = d.title || '';

    const stageEl = card.querySelector('.stage-pill');
    const nextStage = d.stageLabel || d.state;
    if (stageEl && stageEl.textContent !== nextStage) stageEl.textContent = nextStage;

    const pctEl = card.querySelector('.dl-percent');
    if (pctEl && pctEl.textContent !== pctText) pctEl.textContent = pctText;

    const fillEl = card.querySelector('.progress-fill');
    if (fillEl) fillEl.style.width = `${pct}%`;

    const metrics = computeMetrics(d);
    let metricsEl = card.querySelector('.dl-metrics');
    if (metrics) {
      if (!metricsEl) {
        metricsEl = document.createElement('div');
        metricsEl.className = 'dl-metrics';
        const span = document.createElement('span');
        metricsEl.appendChild(span);
        const actionsEl = card.querySelector('.dl-actions');
        card.insertBefore(metricsEl, actionsEl);
      }
      const span = metricsEl.firstElementChild;
      if (span && span.textContent !== metrics) span.textContent = metrics;
    } else if (metricsEl) {
      metricsEl.remove();
    }
  }

  function flushDownloadUpdates() {
    renderConcurrencyControls();

    const list = getFilteredDownloads();
    const sig = `${state.lang}|${state.downloadFilter}|` + list.map((d) => `${d.id}:${d.state}:${d.engine || 'fast'}`).join(',');

    if (!forceFullDownloadRender && sig === lastListSig) {
      // Fast path: update only dirty cards in place (zero innerHTML, zero scroll jank!)
      dirtyDownloadIds.forEach((id) => {
        const card = cardMap.get(id);
        if (!card) return;
        const item = state.downloads.find((x) => x.id === id);
        if (item) patchCardInPlace(card, item);
      });
      dirtyDownloadIds.clear();
      return;
    }

    forceFullDownloadRender = false;
    dirtyDownloadIds.clear();
    lastListSig = sig;
    renderDownloadsFull(list);
  }

  function renderDownloads() {
    renderConcurrencyControls();
    const list = getFilteredDownloads();
    lastListSig = `${state.lang}|${state.downloadFilter}|` + list.map((d) => `${d.id}:${d.state}:${d.engine || 'fast'}`).join(',');
    renderDownloadsFull(list);
  }

  function renderDownloadsFull(list) {
    cardMap.clear();
    const container = $('downloadList');
    if (list.length === 0) {
      container.innerHTML = `<div class="empty-state">${t('emptyDownloads')}</div>`;
      return;
    }

    container.innerHTML = list.map((d) => {
      const pct = Math.max(0, Math.min(100, Number(d.progress || 0)));
      const isRunning = ['QUEUED', 'FETCHING', 'DOWNLOADING', 'MERGING', 'SAVING'].includes(d.state);
      const isPaused = d.state === 'PAUSED';
      const badgeLabel = d.presetId.startsWith('mp3') ? d.presetId.toUpperCase().replace('_', ' ') : d.presetId.toUpperCase();
      const engineBadge = d.engine === 'ytdlp' ? 'yt-dlp' : '⚡ Fast';
      const thumb = d.thumbnail || guessThumb(d.url);
      const metrics = computeMetrics(d);

      let actions = '';
      if (isRunning && d.state !== 'MERGING' && d.state !== 'SAVING') {
        actions = `
          <button class="btn-ghost" data-act="pause" data-id="${d.id}">⏸ ${t('pauseBtn')}</button>
          <button class="btn-ghost danger" data-act="cancel" data-id="${d.id}">${t('cancelBtn')}</button>`;
      } else if (isRunning) {
        actions = `<button class="btn-ghost danger" data-act="cancel" data-id="${d.id}">${t('cancelBtn')}</button>`;
      } else if (isPaused) {
        actions = `
          <button class="btn-primary" data-act="resume" data-id="${d.id}">▶ ${t('resumeBtn')}</button>
          <button class="btn-ghost danger" data-act="cancel" data-id="${d.id}">${t('cancelBtn')}</button>`;
      } else if (d.state === 'COMPLETED') {
        actions = `
          <button class="btn-primary" data-act="open" data-id="${d.id}">${t('openBtn')}</button>
          <button class="btn-ghost" data-act="share" data-id="${d.id}">${t('shareBtn')}</button>
          <button class="btn-ghost danger" data-act="delete" data-id="${d.id}">${t('deleteBtn')}</button>`;
      } else {
        actions = `
          <button class="btn-primary" data-act="retry" data-id="${d.id}">${t('retryBtn')}</button>
          <button class="btn-ghost danger" data-act="delete" data-id="${d.id}">${t('deleteBtn')}</button>`;
      }

      return `
        <article class="dl-card state-${d.state}" data-id="${d.id}">
          <div class="dl-top">
            <div class="dl-thumb-wrap">
              <img src="${escapeHtml(thumb)}" alt="" loading="lazy" decoding="async" onerror="this.style.opacity=0.2" />
              <span class="format-badge">${escapeHtml(badgeLabel)}</span>
            </div>
            <div class="dl-meta">
              <div class="dl-title">${escapeHtml(d.title)}</div>
              <div class="dl-sub-row">
                <div class="stage-group">
                  <span class="stage-pill ${d.state}">${escapeHtml(d.stageLabel || d.state)}</span>
                  <span class="engine-tag ${d.engine === 'ytdlp' ? 'ytdlp' : 'fast'}">${engineBadge}</span>
                </div>
                <span class="dl-percent">${pct.toFixed(pct >= 100 || pct === 0 ? 0 : 1)}%</span>
              </div>
            </div>
          </div>
          <div class="progress-track">
            <div class="progress-fill ${d.state}" style="width:${pct}%"></div>
          </div>
          ${metrics ? `<div class="dl-metrics"><span>${escapeHtml(metrics)}</span></div>` : ''}
          ${d.savedPath ? `<div class="dl-path">📁 ${escapeHtml(d.savedPath)}</div>` : ''}
          ${d.errorMessage ? `<div class="dl-error">⚠ ${escapeHtml(d.errorMessage)}</div>` : ''}
          <div class="dl-actions">${actions}</div>
        </article>`;
    }).join('');

    container.querySelectorAll('.dl-card[data-id]').forEach((el) => {
      cardMap.set(el.dataset.id, el);
    });
  }

  function renderFeeds() {
    $('channelChips').innerHTML = state.channels.map((ch) => `
      <span class="ch-chip">${escapeHtml(ch.name)} <button data-rm="${ch.id}" type="button">&times;</button></span>
    `).join('');

    $('channelChips').querySelectorAll('button[data-rm]').forEach((b) => {
      b.addEventListener('click', () => {
        if (isNative) window.TubeFlowNative.removeChannel(b.dataset.rm);
      });
    });

    if (state.feeds.length === 0) {
      $('feedList').innerHTML = `<div class="empty-state">${t('emptyFeed')}</div>`;
      return;
    }

    $('feedList').innerHTML = state.feeds.map((v) => `
      <div class="feed-card">
        <img src="${escapeHtml(v.thumbnail)}" alt="" />
        <div class="feed-body">
          <div>
            <div class="feed-title">${escapeHtml(v.title)}</div>
            <div class="feed-meta">${escapeHtml(v.channel)}</div>
          </div>
          <div class="feed-btns">
            <button class="btn-ghost" data-watch="${escapeHtml(v.url)}" type="button">${t('watchBtn')}</button>
            <button class="btn-primary" data-dl="${escapeHtml(v.url)}" data-title="${escapeHtml(v.title)}" data-thumb="${escapeHtml(v.thumbnail)}" data-ch="${escapeHtml(v.channel)}" type="button">${t('fetchBtn')}</button>
          </div>
        </div>
      </div>
    `).join('');

    $('feedList').querySelectorAll('button[data-watch]').forEach((b) => {
      b.addEventListener('click', () => {
        state.ytBrowserOpen = true;
        $('ytOverlayBanner').classList.remove('hidden');
        switchTab('youtube', b.dataset.watch);
      });
    });
    $('feedList').querySelectorAll('button[data-dl]').forEach((b) => {
      b.addEventListener('click', () => {
        openQualitySheet(b.dataset.dl, b.dataset.title, b.dataset.thumb, b.dataset.ch);
      });
    });
  }

  function saveSettings() {
    if (isNative) {
      window.TubeFlowNative.saveSettings(JSON.stringify({
        lang: state.lang,
        defaultQuality: state.defaultQuality,
        maxConcurrent: state.maxConcurrent,
        videoThreads: state.videoThreads,
        audioThreads: state.audioThreads
      }));
    }
  }

  function triggerBadgePop() {
    const dlNav = document.querySelector('.nav-item[data-tab="downloads"]');
    const badge = $('activeBadge');
    [dlNav, badge].forEach((el) => {
      if (!el) return;
      el.classList.remove('pop');
      // Force reflow so rapid consecutive downloads replay the bounce
      void el.offsetWidth;
      el.classList.add('pop');
      setTimeout(() => el.classList.remove('pop'), 450);
    });
  }

  function playPreviewFlyAnimation(thumbnailUrl) {
    const fly = document.createElement('div');
    fly.className = 'fly-thumb';
    if (thumbnailUrl) {
      const img = document.createElement('img');
      img.src = thumbnailUrl;
      img.alt = '';
      img.onerror = () => { fly.textContent = '⬇'; };
      fly.appendChild(img);
    } else {
      fly.textContent = '⬇';
    }
    const w = window.innerWidth;
    const h = window.innerHeight;
    const startX = (w / 2) - 33;
    const startY = (h * 0.56) - 21;
    const dlNav = document.querySelector('.nav-item[data-tab="downloads"]');
    const rect = dlNav ? dlNav.getBoundingClientRect() : { left: w * 0.625, top: h - 38, width: 0, height: 0 };
    const endX = (rect.left + rect.width / 2) - 33;
    const endY = (rect.top + rect.height / 2) - 21;
    const ctrlX = startX + (w * 0.16);
    const ctrlY = startY - 64;

    fly.style.left = '0px';
    fly.style.top = '0px';
    fly.style.transform = `translate3d(${startX}px, ${startY}px, 0) scale(1)`;
    document.body.appendChild(fly);

    const startTs = performance.now();
    const duration = 640;
    const step = (now) => {
      const t = Math.min(1, (now - startTs) / duration);
      const ease = t < 0.5 ? 2 * t * t : 1 - Math.pow(-2 * t + 2, 2) / 2;
      const inv = 1 - ease;
      const x = inv * inv * startX + 2 * inv * ease * ctrlX + ease * ease * endX;
      const y = inv * inv * startY + 2 * inv * ease * ctrlY + ease * ease * endY;
      const scale = 1 - (0.76 * ease);
      fly.style.transform = `translate3d(${x}px, ${y}px, 0) scale(${scale}) rotate(${10 * ease}deg)`;
      fly.style.opacity = ease < 0.72 ? '1' : String(Math.max(0, 1 - (ease - 0.72) / 0.28));
      if (t < 1) requestAnimationFrame(step);
      else {
        fly.remove();
        triggerBadgePop();
      }
    };
    requestAnimationFrame(step);
  }

  function setMaxConcurrent(val) {
    const num = Math.max(1, Math.min(4, Number(val) || 2));
    state.maxConcurrent = num;
    saveSettings();
    renderConcurrencyControls();
    showToast(state.lang === 'bn'
      ? `একসাথে সর্বোচ্চ ${num}টি ডাউনলোড চালু থাকবে`
      : `Up to ${num} simultaneous download${num > 1 ? 's' : ''}`);
  }

  function showToast(msg) {
    const el = $('toast');
    el.textContent = msg;
    el.classList.remove('hidden');
    clearTimeout(showToast._t);
    showToast._t = setTimeout(() => el.classList.add('hidden'), 2600);
  }

  function guessThumb(url) {
    const m = (url || '').match(/(?:v=|youtu\.be\/|shorts\/)([A-Za-z0-9_-]{11})/);
    return m ? `https://i.ytimg.com/vi/${m[1]}/hqdefault.jpg` : '';
  }

  function escapeHtml(s) {
    return String(s || '').replace(/[&<>"']/g, (c) => ({
      '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;'
    }[c]));
  }

  // Browser preview mock data ONLY when not running inside the Android APK
  function seedBrowserPreview() {
    state.maxConcurrent = 2;
    state.storage = { label: 'SD Card (A1B2-C3D4) / Movies / TubeFlow', isCustom: true, isSdCard: true };
    state.downloads = [
      {
        id: 'demo1',
        url: 'https://www.youtube.com/watch?v=LXb3EKWsInQ',
        presetId: '4k',
        title: 'COSTA RICA IN 4K 60fps HDR (Ultra HD)',
        thumbnail: 'https://i.ytimg.com/vi/LXb3EKWsInQ/hqdefault.jpg',
        state: 'DOWNLOADING',
        progress: 68.4,
        speed: '746 KB/s',
        downloadedSize: '234.0 MB',
        totalSize: '342.1 MB',
        eta: '02:28',
        stageLabel: 'Downloading video'
      },
      {
        id: 'demo2',
        url: 'https://www.youtube.com/watch?v=aqz-KE-bpKQ',
        presetId: '720p',
        title: 'Big Buck Bunny 60fps — Blender Studio',
        thumbnail: 'https://i.ytimg.com/vi/aqz-KE-bpKQ/hqdefault.jpg',
        state: 'DOWNLOADING',
        progress: 42.1,
        speed: '683 KB/s',
        downloadedSize: '49.8 MB',
        totalSize: '118.4 MB',
        eta: '01:43',
        stageLabel: 'Downloading video'
      },
      {
        id: 'demo_q1',
        url: 'https://www.youtube.com/watch?v=YE7VzlLtp-4',
        presetId: '1080p',
        title: 'Queued Video #1 — Starts automatically',
        thumbnail: 'https://i.ytimg.com/vi/YE7VzlLtp-4/hqdefault.jpg',
        state: 'QUEUED',
        progress: 0,
        speed: '',
        downloadedSize: '',
        totalSize: '',
        eta: '',
        stageLabel: 'Queued #1'
      },
      {
        id: 'demo_q2',
        url: 'https://www.youtube.com/watch?v=eRsGyueVLvQ',
        presetId: '720p',
        title: 'Queued Video #2 — Waiting in line',
        thumbnail: 'https://i.ytimg.com/vi/eRsGyueVLvQ/hqdefault.jpg',
        state: 'QUEUED',
        progress: 0,
        speed: '',
        downloadedSize: '',
        totalSize: '',
        eta: '',
        stageLabel: 'Queued #2'
      },
      {
        id: 'demo3',
        url: 'https://www.youtube.com/watch?v=dQw4w9WgXcQ',
        presetId: 'mp3_320',
        title: 'Sample Audio Track (320kbps MP3 + Cover Art)',
        thumbnail: 'https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg',
        state: 'COMPLETED',
        progress: 100,
        totalSize: '8.9 MB',
        savedPath: 'SD Card / Movies / TubeFlow / Sample Audio Track.mp3',
        stageLabel: 'Completed'
      }
    ];
    state.feeds = [
      {
        videoId: 'LXb3EKWsInQ',
        url: 'https://www.youtube.com/watch?v=LXb3EKWsInQ',
        title: 'COSTA RICA IN 4K 60fps HDR (Ultra HD)',
        channel: 'Jacob + Katie Schwarz',
        thumbnail: 'https://i.ytimg.com/vi/LXb3EKWsInQ/hqdefault.jpg'
      }
    ];
  }

  function handleMockAction(act, id) {
    if (act === 'delete') {
      state.downloads = state.downloads.filter((d) => d.id !== id);
      renderDownloads();
    } else if (act === 'cancel') {
      const tItem = state.downloads.find((d) => d.id === id);
      if (tItem) { tItem.state = 'CANCELLED'; tItem.stageLabel = 'Cancelled'; renderDownloads(); }
    }
  }

  // Native Event Bus called from Kotlin MainActivity
  window.__TubeFlow = {
    handleBack() {
      if (!$('qualityModal').classList.contains('hidden')) {
        closeQualitySheet();
        return 'handled';
      }
      if (!$('cookieModal').classList.contains('hidden')) {
        closeCookieModal();
        return 'handled';
      }
      if (state.activeTab !== 'youtube') {
        switchTab('youtube');
        return 'handled';
      }
      if (state.ytBrowserOpen) {
        state.ytBrowserOpen = false;
        $('ytOverlayBanner').classList.add('hidden');
        nativeSetYt(false, '');
        return 'handled';
      }
      return 'root';
    },

    emit(eventName, rawPayload) {
      let data = {};
      try { data = typeof rawPayload === 'string' ? JSON.parse(rawPayload) : rawPayload; } catch (_) {}

      if (eventName === 'onEngineStatus') {
        state.engineState = data.state || 'READY';
        renderEnginePill();
      } else if (eventName === 'onDownloadProgress') {
        const idx = state.downloads.findIndex((d) => d.id === data.id);
        if (idx >= 0) state.downloads[idx] = data;
        else state.downloads.unshift(data);
        scheduleDownloadUpdate(data.id);
      } else if (eventName === 'onDownloadsRefresh') {
        state.downloads = Array.isArray(data) ? data : [];
        scheduleDownloadUpdate(null);
      } else if (eventName === 'onStoragePicked') {
        state.storage = data;
        renderStorageAndAccount();
        showToast(state.lang === 'bn' ? 'ফোল্ডার সেভ হয়েছে!' : 'Folder saved!');
      } else if (eventName === 'onCookiesChanged') {
        if (data.ok === false) {
          showToast(data.error || 'Cookie error');
        } else {
          state.cookies = data;
          renderStorageAndAccount();
          showToast(data.connected
            ? (state.lang === 'bn' ? 'কুকি যুক্ত হয়েছে!' : 'Cookies saved!')
            : (state.lang === 'bn' ? 'কুকি মুছে ফেলা হয়েছে' : 'Cookies cleared'));
        }
      } else if (eventName === 'onVideoInfo') {
        const cb = state.pendingCallbacks[data.callbackId];
        if (cb) { cb(data); delete state.pendingCallbacks[data.callbackId]; }
      } else if (eventName === 'onOpenQualitySheet') {
        openQualitySheet(data.url, data.title || '');
      } else if (eventName === 'onSharedUrl') {
        $('urlInput').value = data.url || '';
        openQualitySheet(data.url || '');
      } else if (eventName === 'onGoogleAuthNotice') {
        showToast(state.lang === 'bn'
          ? 'Google লগইন ব্লক হলে Settings থেকে কুকি যুক্ত করুন'
          : 'If Google blocks login, import cookies in Settings');
      } else if (eventName === 'onBackExitHint') {
        showToast(state.lang === 'bn' ? 'বের হতে আবার ব্যাক চাপুন' : 'Press back again to exit');
      } else if (eventName === 'onFeedsLoaded') {
        state.accountSynced = !!data.accountSynced;
        state.channels = data.channels || state.channels;
        state.feeds = data.videos || [];
        renderFeeds();
      } else if (eventName === 'onChannelAdded') {
        showToast(data.ok ? (state.lang === 'bn' ? 'চ্যানেল যোগ হয়েছে!' : 'Channel added!') : (data.error || 'Error'));
        if (data.ok) $('channelInput').value = '';
      } else if (eventName === 'onDownloadBadgePop') {
        triggerBadgePop();
      } else if (eventName === 'onYtDlpUpdated') {
        if (data.ok && data.version) {
          $('engineDetailText').textContent = `TubeFlow v1.4.0 • yt-dlp ${data.version}`;
        }
        showToast(data.ok ? `yt-dlp: ${data.version || data.status}` : (data.error || 'Update failed'));
      }
    }
  };

  function bindEvents() {
    document.querySelectorAll('.nav-item').forEach((btn) => {
      btn.addEventListener('click', () => switchTab(btn.dataset.tab));
    });

    $('downloadList').addEventListener('click', (e) => {
      const btn = e.target.closest('button[data-act]');
      if (!btn) return;
      const id = btn.dataset.id;
      const act = btn.dataset.act;
      if (!isNative) return handleMockAction(act, id);
      if (act === 'pause') window.TubeFlowNative.pauseDownload(id);
      if (act === 'resume') window.TubeFlowNative.resumeDownload(id);
      if (act === 'cancel') window.TubeFlowNative.cancelDownload(id);
      if (act === 'retry') window.TubeFlowNative.retryDownload(id);
      if (act === 'delete') window.TubeFlowNative.deleteDownload(id);
      if (act === 'open') window.TubeFlowNative.openDownloadedFile(id);
      if (act === 'share') window.TubeFlowNative.shareDownloadedFile(id);
    });

    document.querySelectorAll('.limit-pill[data-limit]').forEach((btn) => {
      btn.addEventListener('click', () => setMaxConcurrent(btn.dataset.limit));
    });
    $('maxConcurrentSelect').addEventListener('change', (e) => {
      setMaxConcurrent(e.target.value);
    });
    $('videoThreadsSelect').addEventListener('change', (e) => {
      state.videoThreads = Math.max(1, Math.min(6, Number(e.target.value) || 3));
      saveSettings();
      showToast(state.lang === 'bn'
        ? `ভিডিও স্পিড কানেকশন: ${state.videoThreads}`
        : `Video connections: ${state.videoThreads}`);
    });
    $('audioThreadsSelect').addEventListener('change', (e) => {
      state.audioThreads = Math.max(1, Math.min(4, Number(e.target.value) || 2));
      saveSettings();
      showToast(state.lang === 'bn'
        ? `অডিও স্পিড কানেকশন: ${state.audioThreads}`
        : `Audio connections: ${state.audioThreads}`);
    });

    $('langToggle').addEventListener('click', () => {
      state.lang = state.lang === 'bn' ? 'en' : 'bn';
      saveSettings();
      applyLanguage();
    });
    $('segBn').addEventListener('click', () => { state.lang = 'bn'; saveSettings(); applyLanguage(); });
    $('segEn').addEventListener('click', () => { state.lang = 'en'; saveSettings(); applyLanguage(); });

    $('defaultQualitySelect').addEventListener('change', (e) => {
      state.defaultQuality = e.target.value;
      saveSettings();
    });

    $('analyzeBtn').addEventListener('click', () => openQualitySheet($('urlInput').value));

    $('openYtBrowserBtn').addEventListener('click', () => {
      state.ytBrowserOpen = true;
      $('ytOverlayBanner').classList.remove('hidden');
      if (isNative) {
        nativeSetYt(true, 'https://m.youtube.com/');
      } else {
        showToast('In the Android APK this opens the embedded YouTube player.');
      }
    });

    $('closeYtBrowserBtn').addEventListener('click', () => {
      state.ytBrowserOpen = false;
      $('ytOverlayBanner').classList.add('hidden');
      nativeSetYt(false, '');
    });

    $('quickStorageCard').addEventListener('click', () => switchTab('settings'));
    $('quickAccountCard').addEventListener('click', () => switchTab('settings'));
    $('feedConnectBtn').addEventListener('click', () => switchTab('settings'));

    $('closeQualityBtn').addEventListener('click', closeQualitySheet);
    $('confirmDownloadBtn').addEventListener('click', () => {
      const { url, title, thumbnail, channel } = state.sheetVideo;
      closeQualitySheet();
      if (isNative) {
        window.TubeFlowNative.startDownload(url, state.selectedPreset, title, thumbnail, channel);
        if (typeof window.TubeFlowNative.playDownloadFlyAnimation === 'function') {
          window.TubeFlowNative.playDownloadFlyAnimation(thumbnail || '');
        } else {
          playPreviewFlyAnimation(thumbnail || '');
        }
      } else {
        state.downloads.unshift({
          id: `mock_${Date.now()}`,
          url,
          presetId: state.selectedPreset,
          title,
          thumbnail,
          state: 'QUEUED',
          progress: 0,
          speed: '',
          downloadedSize: '',
          totalSize: '',
          eta: '',
          stageLabel: 'Queued'
        });
        scheduleDownloadUpdate(null);
        playPreviewFlyAnimation(thumbnail || '');
      }
      // Stay right on the current page (YouTube video / Home / Updates) — do NOT jump to Downloads tab!
      showToast(state.lang === 'bn' ? 'ডাউনলোড কিউতে যোগ হয়েছে' : 'Added to downloads');
    });

    document.querySelectorAll('.pill[data-filter]').forEach((p) => {
      p.addEventListener('click', () => {
        state.downloadFilter = p.dataset.filter;
        document.querySelectorAll('.pill[data-filter]').forEach((x) => x.classList.toggle('active', x === p));
        renderDownloads();
      });
    });

    $('pickFolderBtn').addEventListener('click', () => {
      if (isNative) window.TubeFlowNative.pickStorageFolder();
      else showToast('Opens Android Storage / SD Card picker in APK');
    });
    $('resetFolderBtn').addEventListener('click', () => {
      if (isNative) window.TubeFlowNative.resetStorageFolder();
    });

    $('browserLoginBtn').addEventListener('click', () => {
      if (isNative) window.TubeFlowNative.openExternalYouTubeLogin();
      else window.open('https://m.youtube.com/', '_blank');
    });
    $('openCookieModalBtn').addEventListener('click', openCookieModal);
    $('closeCookieBtn').addEventListener('click', closeCookieModal);
    $('pickCookieFileBtn').addEventListener('click', () => {
      if (isNative) window.TubeFlowNative.pickCookieFile();
    });
    $('saveCookieBtn').addEventListener('click', () => {
      const txt = $('cookieTextarea').value;
      if (isNative) {
        const res = JSON.parse(window.TubeFlowNative.saveCookies(txt));
        if (res.ok) {
          $('cookieTextarea').value = '';
          closeCookieModal();
        } else {
          showToast(res.error || 'Invalid cookie text');
        }
      } else {
        state.cookies = { connected: true, cookieCount: 12 };
        renderStorageAndAccount();
        closeCookieModal();
      }
    });
    $('clearCookiesBtn').addEventListener('click', () => {
      if (isNative) window.TubeFlowNative.clearCookies();
      else { state.cookies = { connected: false, cookieCount: 0 }; renderStorageAndAccount(); }
    });

    $('refreshFeedBtn').addEventListener('click', () => {
      if (isNative) {
        window.TubeFlowNative.fetchFeeds();
        showToast(state.lang === 'bn' ? 'আপডেট লোড হচ্ছে...' : 'Refreshing updates...');
      }
    });
    $('addChannelBtn').addEventListener('click', () => {
      const val = $('channelInput').value.trim();
      if (!val) return;
      if (isNative) window.TubeFlowNative.addChannel(val);
    });

    $('updateEngineBtn').addEventListener('click', () => {
      if (isNative) {
        showToast(state.lang === 'bn' ? 'yt-dlp আপডেট চেক হচ্ছে...' : 'Checking yt-dlp updates...');
        window.TubeFlowNative.updateYtDlp();
      }
    });
  }

  function bootstrap() {
    if (isNative) {
      try {
        const init = JSON.parse(window.TubeFlowNative.getInitialState());
        state.lang = init.settings?.lang || 'bn';
        state.defaultQuality = init.settings?.defaultQuality || '1080p';
        state.maxConcurrent = Math.max(1, Math.min(4, Number(init.settings?.maxConcurrent) || 2));
        state.videoThreads = Math.max(1, Math.min(6, Number(init.settings?.videoThreads) || 3));
        state.audioThreads = Math.max(1, Math.min(4, Number(init.settings?.audioThreads) || 2));
        state.storage = init.storage || state.storage;
        state.cookies = init.cookies || state.cookies;
        state.downloads = init.downloads || [];
        state.channels = init.channels || [];
        state.engineState = init.engineState || 'INITIALIZING';
        if (init.ytdlpVersion) {
          $('engineDetailText').textContent = `TubeFlow v${init.appVersion || '1.4.0'} • yt-dlp ${init.ytdlpVersion}`;
        }
      } catch (_) {}
    } else {
      seedBrowserPreview();
    }
    $('defaultQualitySelect').value = state.defaultQuality;
    $('maxConcurrentSelect').value = String(state.maxConcurrent);
    $('videoThreadsSelect').value = String(state.videoThreads);
    $('audioThreadsSelect').value = String(state.audioThreads);
    bindEvents();
    applyLanguage();
  }

  bootstrap();
})();
