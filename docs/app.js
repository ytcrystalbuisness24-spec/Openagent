// Openagent motion graphics, device-aware auto-downloader, and live terminal typing demo

(function initDeviceAutoDownloader() {
  const btn = document.getElementById('smart-download-btn');
  const pill = document.getElementById('detected-device-pill');
  const sub = document.getElementById('smart-download-sub');
  if (!btn || !pill || !sub) return;

  const BETA_TAG = 'v3.0.0-beta.2';
  const BASE = `https://github.com/ytcrystalbuisness24-spec/Openagent/releases/download/${BETA_TAG}`;
  const TARGETS = {
    'android-arm64': {
      badge: 'Detected: Android (ARM64 / Standard)',
      label: `Download Android APK (${BETA_TAG})`,
      url: `${BASE}/Openagent-${BETA_TAG}.apk`,
      hint: 'Recommended for almost all Android phones & tablets (arm64-v8a). Installs cleanly over existing Openagent without losing data.'
    },
    'android-chroot': {
      badge: 'Selected: Android (ARM64 + Rooted Ubuntu Chroot)',
      label: `Download Android Chroot APK (${BETA_TAG})`,
      url: `${BASE}/Openagent-${BETA_TAG}-chroot.apk`,
      hint: 'Includes the Ubuntu Chroot Linux bridge binary for rooted Android devices.'
    },
    'android-x86_64': {
      badge: 'Detected: Android (x86_64 / Chromebook)',
      label: `Download Android x86_64 APK (${BETA_TAG})`,
      url: `${BASE}/Openagent-${BETA_TAG}-x86_64.apk`,
      hint: 'Built for x86_64 Chromebooks, Intel/AMD Android tablets, and emulators.'
    },
    windows: {
      badge: 'Detected: Windows Desktop (x64)',
      label: `Download for Windows (${BETA_TAG})`,
      url: `${BASE}/Openagent-Desktop-${BETA_TAG}-windows-x64.zip`,
      hint: 'Portable Openagent Desktop (.exe + runtime). MSI installer & Windows CLI Bridge (.exe) are also available on the Release page.'
    },
    linux: {
      badge: 'Detected: Linux Desktop (amd64 .deb)',
      label: `Download for Linux .deb (${BETA_TAG})`,
      url: `${BASE}/Openagent-Desktop-${BETA_TAG}-linux-amd64.deb`,
      hint: 'Debian/Ubuntu .deb package. Portable .tar.gz & Linux CLI Bridge (amd64/arm64) are also available on the Release page.'
    }
  };

  function applyTarget(key, isAuto) {
    const t = TARGETS[key] || TARGETS['android-arm64'];
    btn.href = t.url;
    btn.textContent = t.label;
    pill.textContent = isAuto ? t.badge : t.badge.replace(/^Detected:/, 'Selected:');
    sub.textContent = t.hint;
    document.querySelectorAll('.platform-btn').forEach((el) => {
      const active = el.dataset.platform === key;
      el.style.borderColor = active ? '#2563EB' : '';
      el.style.background = active ? 'rgba(37, 99, 235, 0.16)' : '';
    });
  }

  async function detectPlatform() {
    const ua = navigator.userAgent || '';
    const plat = (navigator.platform || '').toLowerCase();
    let arch = '';
    let uadPlat = '';
    if (navigator.userAgentData) {
      uadPlat = (navigator.userAgentData.platform || '').toLowerCase();
      try {
        const hi = await navigator.userAgentData.getHighEntropyValues(['architecture', 'platform']);
        arch = (hi.architecture || '').toLowerCase();
        if (hi.platform) uadPlat = hi.platform.toLowerCase();
      } catch (_) {}
    }

    const isAndroid = /android/i.test(ua) || uadPlat === 'android';
    if (isAndroid) {
      if (/(x86_64|x86|amd64|i686)/i.test(ua) || /(x86|amd64)/i.test(arch) || /(x86|amd64)/i.test(plat)) {
        return 'android-x86_64';
      }
      return 'android-arm64';
    }
    if (/windows|win32|win64/i.test(ua) || uadPlat === 'windows' || plat.includes('win')) {
      return 'windows';
    }
    if (/linux|x11/i.test(ua) || uadPlat === 'linux' || plat.includes('linux')) {
      return 'linux';
    }
    return 'android-arm64';
  }

  document.querySelectorAll('.platform-btn').forEach((el) => {
    el.addEventListener('click', () => applyTarget(el.dataset.platform, false));
  });

  detectPlatform().then((key) => applyTarget(key, true));
})();

document.querySelectorAll('.tilt-card').forEach((card) => {
  card.addEventListener('pointermove', (e) => {
    const rect = card.getBoundingClientRect();
    const x = (e.clientX - rect.left) / rect.width - 0.5;
    const y = (e.clientY - rect.top) / rect.height - 0.5;
    card.style.transform = `perspective(800px) rotateX(${(-y * 8).toFixed(2)}deg) rotateY(${(x * 8).toFixed(2)}deg) translateY(-2px)`;
  });
  card.addEventListener('pointerleave', () => {
    card.style.transform = 'perspective(800px) rotateX(0deg) rotateY(0deg) translateY(0)';
  });
});

const revealObserver = new IntersectionObserver(
  (entries) => {
    entries.forEach((entry) => {
      if (entry.isIntersecting) {
        entry.target.classList.add('visible');
        revealObserver.unobserve(entry.target);
      }
    });
  },
  { threshold: 0.12 }
);

document.querySelectorAll('.reveal').forEach((el) => revealObserver.observe(el));

const terminalEl = document.getElementById('live-terminal-lines');
if (terminalEl) {
  const frames = [
    [
      '<span style="color:#38bdf8">$</span> openagent status --unified-clis',
      '<span style="color:#34d399">[✓]</span> Antigravity (:8081) · Google OAuth ready',
      '<span style="color:#34d399">[✓]</span> Codex (:8082) · OpenAI ChatGPT session active',
      '<span style="color:#34d399">[✓]</span> Claude Code (:8083) · Claude Sonnet router active',
      '<span style="color:#34d399">[✓]</span> OpenCode (:8084) · Free built-in models ready',
      '<span style="color:#34d399">[✓]</span> DeepSeek Harness (:8085) · Node.js + pnpm &amp; NVIDIA NIM / Groq ready'
    ],
    [
      '<span style="color:#a78bfa">$</span> jarvis run --scope workspace "Refactor Jetpack Compose Screen"',
      '<span style="color:#94a3b8">[Jarvis]</span> Scope: In-App Workspace &amp; Terminal only (Zero Accessibility permission)',
      '<span style="color:#38bdf8">[Router]</span> Selected Openagent Agent + Keystore Encrypted ENV',
      '<span style="color:#34d399">[Done]</span> Build verified with &lt;200 DEX registers.'
    ],
    [
      '<span style="color:#fb7185">$</span> hypron-live voice --lang auto "Open YouTube and search Android coding"',
      '<span style="color:#34d399">[HypronGuardian]</span> Target verified SAFE (non-financial)',
      '<span style="color:#38bdf8">[HypronLive]</span> Launched YouTube · ML Kit OCR located Search bar · Executed tap',
      '<span style="color:#f59e0b">[Guard]</span> Switching to UPI app detected → Hypron Live paused for banking security.'
    ]
  ];

  let idx = 0;
  const renderFrame = () => {
    terminalEl.innerHTML = frames[idx].map((line) => `<div>${line}</div>`).join('');
    idx = (idx + 1) % frames.length;
  };
  renderFrame();
  setInterval(renderFrame, 4200);
}
