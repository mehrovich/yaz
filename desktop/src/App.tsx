import { useEffect, useState } from "react";
import { invoke } from "@tauri-apps/api/core";
import { listen } from "@tauri-apps/api/event";
import { LANGUAGE_CATALOG, MODEL_CATALOG } from "./lib/catalog";
import type {
  AppSettings,
  DictationStatus,
  ModelDownloadProgress,
  PermissionsStatus,
} from "./types";

type UiLang = "fa" | "en";

interface HistoryEntry {
  id: string;
  text: string;
  createdAt: number;
}

const HISTORY_KEY = "yazdum_history";
const UI_LANG_KEY = "yazdum_ui_lang";

const DEFAULT_SETTINGS: AppSettings = {
  engineMode: "tinyasr",
  selectedModelId: "tinyasr-fa",
  languageCode: "fa",
  hotkey: "CommandOrControl+Shift+Space",
  numThreads: 4,
  autoPaste: true,
  autoCopy: true,
  themeMode: "dark",
  geminiApiKey: "",
  groqApiKey: "",
};

const EMPTY_STATUS: DictationStatus = {
  state: "idle",
  committedText: "",
  previewText: "",
  fullText: "",
  lastError: null,
};

const HOTKEY_PRESETS = [
  { label: "Cmd/Ctrl + Shift + Space", value: "CommandOrControl+Shift+Space" },
  { label: "Option/Alt + Space", value: "Alt+Space" },
  { label: "Cmd/Ctrl + Option + Space", value: "CommandOrControl+Alt+Space" },
];

const COPY = {
  fa: {
    offlineBadge: "۱۰۰٪ آفلاین · بدون ارسال داده",
    permsTitle: "۰. راه‌اندازی اولیه و مجوزها",
    permsWarn: "نیاز به تأیید",
    permsDesc:
      "برای اینکه Yazdum بدون مشکل صدات رو بشنوه و متن رو مستقیم توی هر فیلدی Paste کنه، همین یک‌بار این دو مجوز رو فعال کن:",
    micTitle: "دسترسی میکروفون (Microphone)",
    micDesc: "برای ضبط صدا و تبدیل گفتار به متن به‌صورت آفلاین",
    a11yTitle: "دسترسی Accessibility",
    a11yDesc: "برای Paste خودکار متن در فیلد فعال سایر برنامه‌ها",
    granted: "تأیید شده ✓",
    openSettings: "باز کردن تنظیمات",
    grantAccess: "تأیید دسترسی",
    enable: "فعال‌سازی",
    step1Title: "۱. تست میکروفون و تبدیل گفتار",
    recording: "در حال ضبط",
    ready: "آماده تست",
    needsModel: "نیاز به مدل",
    micPermBtn: "مجوز میکروفون",
    copyText: "کپی متن",
    copied: "کپی شد ✓",
    clear: "پاک کردن",
    stop: "توقف",
    startTest: "شروع تست",
    placeholderReady:
      "روی «شروع تست» بزن و صحبت کن؛ بعد از اتمام می‌توانی متن را همین‌جا ویرایش کنی.",
    placeholderNoModel: "اول از بخش پایین یک مدل آفلاین دانلود کن.",
    step2Title: "۲. میانبر ظاهر شدن اپ",
    active: "فعال",
    pressKeys: "کلیدها را فشار بده... (Esc انصراف)",
    cancel: "انصراف",
    recordHotkey: "ثبت میانبر جدید",
    testOverlay: "تست نوار شناور",
    a11yPermBtn: "مجوز Accessibility (Paste خودکار)",
    hotkeyActive: (k: string) => `میانبر فعال شد: ${k}`,
    shortcutNote:
      "با زدن میانبر از هر جایی، نوار شناور پایین صفحه ظاهر می‌شود، گوش می‌دهد و با زدن دوباره میانبر (یا ✓) متن را در فیلد فعال Paste می‌کند.",
    step3Title: "۳. دانلود و انتخاب مدل آفلاین (TinyASR)",
    modelsInstalled: (n: number) => `${n} مدل نصب‌شده`,
    selected: "انتخاب‌شده",
    installed: "نصب‌شده",
    download: "دانلود",
    select: "انتخاب",
    delete: "حذف",
    historyTitle: "۴. تاریخچه اخیر (ذخیره محلی)",
    clearHistory: "پاک کردن همه",
    historyEmpty: "هنوز متنی ثبت نشده است.",
  },
  en: {
    offlineBadge: "100% Offline · No Data Sent",
    permsTitle: "0. Initial Setup & Permissions",
    permsWarn: "Action needed",
    permsDesc:
      "Grant these two permissions once so Yazdum can hear your voice offline and paste directly into any active app:",
    micTitle: "Microphone Access",
    micDesc: "Required for local offline speech-to-text capture",
    a11yTitle: "Accessibility Access",
    a11yDesc: "Required for automatic paste into the active text field",
    granted: "Granted ✓",
    openSettings: "Open Settings",
    grantAccess: "Grant Access",
    enable: "Enable",
    step1Title: "1. Microphone Test & Dictation",
    recording: "Recording",
    ready: "Ready",
    needsModel: "Model needed",
    micPermBtn: "Mic Permission",
    copyText: "Copy",
    copied: "Copied ✓",
    clear: "Clear",
    stop: "Stop",
    startTest: "Start Dictation",
    placeholderReady:
      "Click Start Dictation and speak. You can edit the transcript right here before copying.",
    placeholderNoModel: "Download an offline model below to get started.",
    step2Title: "2. Global Shortcut",
    active: "Active",
    pressKeys: "Press shortcut keys... (Esc to cancel)",
    cancel: "Cancel",
    recordHotkey: "Record Shortcut",
    testOverlay: "Test Floating Bar",
    a11yPermBtn: "Accessibility Settings (Auto-Paste)",
    hotkeyActive: (k: string) => `Shortcut active: ${k}`,
    shortcutNote:
      "Press the shortcut anywhere to summon the floating dictation pill. Press again (or ✓) to paste into your focused input.",
    step3Title: "3. Offline Models (TinyASR)",
    modelsInstalled: (n: number) => `${n} installed`,
    selected: "SELECTED",
    installed: "INSTALLED",
    download: "Download",
    select: "Select",
    delete: "Delete",
    historyTitle: "4. Recent History (Local Only)",
    clearHistory: "Clear All",
    historyEmpty: "No transcriptions yet.",
  },
} as const;

function loadHistory(): HistoryEntry[] {
  try {
    const raw = localStorage.getItem(HISTORY_KEY);
    if (!raw) return [];
    const parsed = JSON.parse(raw);
    return Array.isArray(parsed) ? parsed.slice(0, 20) : [];
  } catch {
    return [];
  }
}

function saveHistory(items: HistoryEntry[]) {
  try {
    localStorage.setItem(HISTORY_KEY, JSON.stringify(items.slice(0, 20)));
  } catch {
    // Ignore storage quota errors.
  }
}

function keyEventToAccelerator(e: KeyboardEvent): string | null {
  const mods: string[] = [];
  if (e.metaKey || e.ctrlKey) mods.push("CommandOrControl");
  if (e.altKey) mods.push("Alt");
  if (e.shiftKey) mods.push("Shift");

  const k = e.key;
  if (["Meta", "Control", "Alt", "Shift"].includes(k)) return null;
  if (mods.length === 0) return null;

  let keyPart = k.toUpperCase();
  if (k === " ") keyPart = "Space";
  else if (k.startsWith("Arrow")) keyPart = k.replace("Arrow", "");
  else if (k.length === 1) keyPart = k.toUpperCase();

  return [...mods, keyPart].join("+");
}

export default function App() {
  const [uiLang, setUiLang] = useState<UiLang>(() => {
    try {
      return localStorage.getItem(UI_LANG_KEY) === "en" ? "en" : "fa";
    } catch {
      return "fa";
    }
  });
  const [settings, setSettings] = useState<AppSettings>(DEFAULT_SETTINGS);
  const [status, setStatus] = useState<DictationStatus>(EMPTY_STATUS);
  const [editableText, setEditableText] = useState("");
  const [history, setHistory] = useState<HistoryEntry[]>(loadHistory);
  const [copiedFlag, setCopiedFlag] = useState(false);
  const [installedIds, setInstalledIds] = useState<Set<string>>(new Set());
  const [downloads, setDownloads] = useState<Record<string, ModelDownloadProgress>>({});
  const [micLevel, setMicLevel] = useState(0);
  const [permissions, setPermissions] = useState<PermissionsStatus | null>(null);
  const [capturingHotkey, setCapturingHotkey] = useState(false);
  const [hotkeyMessage, setHotkeyMessage] = useState<string | null>(null);
  const [errorMsg, setErrorMsg] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  const t = COPY[uiLang];

  function switchUiLang(next: UiLang) {
    setUiLang(next);
    try {
      localStorage.setItem(UI_LANG_KEY, next);
    } catch {
      // Ignore storage errors.
    }
  }

  function pushHistory(text: string) {
    const clean = text.trim();
    if (!clean) return;
    setHistory((prev) => {
      if (prev[0]?.text === clean) return prev;
      const next = [
        { id: `${Date.now()}-${Math.random().toString(36).slice(2, 7)}`, text: clean, createdAt: Date.now() },
        ...prev,
      ].slice(0, 20);
      saveHistory(next);
      return next;
    });
  }

  async function refreshInstalled() {
    try {
      const ids = await invoke<string[]>("get_installed_models");
      setInstalledIds(new Set(ids));
    } catch {
      // Ignore outside Tauri runtime.
    }
  }

  async function refreshPermissions() {
    try {
      const perms = await invoke<PermissionsStatus>("get_permissions_status");
      setPermissions(perms);
    } catch {
      // Ignore outside Tauri runtime.
    }
  }

  useEffect(() => {
    invoke<AppSettings>("get_settings").then(setSettings).catch(() => {});
    invoke<DictationStatus>("get_dictation_status")
      .then((s) => {
        setStatus(s);
        if (s.fullText) setEditableText(s.fullText);
      })
      .catch(() => {});
    refreshInstalled();
    refreshPermissions();

    const unlistenDictation = listen<DictationStatus>("dictation-update", (event) => {
      setStatus(event.payload);
      if (event.payload.state === "idle" && event.payload.fullText.trim()) {
        setEditableText(event.payload.fullText.trim());
        pushHistory(event.payload.fullText);
      }
      if (event.payload.lastError) {
        setErrorMsg(event.payload.lastError);
      }
    });

    const unlistenDownload = listen<ModelDownloadProgress>(
      "model-download-progress",
      (event) => {
        const payload = event.payload;
        setDownloads((prev) => ({ ...prev, [payload.modelId]: payload }));
        if (payload.done) {
          refreshInstalled();
          if (payload.error) {
            setErrorMsg(payload.error);
          }
        }
      },
    );

    const unlistenMic = listen<number>("mic-level", (event) => {
      setMicLevel(event.payload);
    });

    return () => {
      unlistenDictation.then((fn) => fn()).catch(() => {});
      unlistenDownload.then((fn) => fn()).catch(() => {});
      unlistenMic.then((fn) => fn()).catch(() => {});
    };
  }, []);

  useEffect(() => {
    if (!permissions) return;
    const allGranted =
      permissions.microphone === "granted" && permissions.accessibility;
    if (allGranted) return;
    const timer = window.setInterval(refreshPermissions, 1500);
    return () => window.clearInterval(timer);
  }, [permissions]);

  useEffect(() => {
    if (!capturingHotkey) return;
    const onKeyDown = (e: KeyboardEvent) => {
      e.preventDefault();
      e.stopPropagation();
      if (e.key === "Escape") {
        setCapturingHotkey(false);
        return;
      }
      const accel = keyEventToAccelerator(e);
      if (accel) {
        setCapturingHotkey(false);
        applyHotkey(accel);
      }
    };
    window.addEventListener("keydown", onKeyDown, true);
    return () => window.removeEventListener("keydown", onKeyDown, true);
  }, [capturingHotkey]);

  async function updateSettings(patch: Partial<AppSettings>) {
    const next = { ...settings, ...patch };
    setSettings(next);
    try {
      await invoke("save_settings", { settings: next });
    } catch {
      // Ignore outside Tauri runtime.
    }
  }

  async function applyHotkey(hotkey: string) {
    setErrorMsg(null);
    setHotkeyMessage(null);
    try {
      const saved = await invoke<string>("set_hotkey", { hotkey });
      setSettings((prev) => ({ ...prev, hotkey: saved }));
      setHotkeyMessage(t.hotkeyActive(saved));
    } catch (err) {
      setErrorMsg(typeof err === "string" ? err : String(err));
    }
  }

  async function toggleDictation() {
    setErrorMsg(null);
    setBusy(true);
    try {
      const updated = await invoke<DictationStatus>("toggle_dictation");
      setStatus(updated);
      if (updated.state === "idle") {
        setMicLevel(0);
        const finalClean = updated.fullText.trim();
        if (finalClean) {
          setEditableText(finalClean);
          pushHistory(finalClean);
          if (settings.autoCopy) {
            await navigator.clipboard.writeText(finalClean).catch(() => {});
          }
        }
      }
    } catch (err) {
      setErrorMsg(typeof err === "string" ? err : String(err));
    } finally {
      setBusy(false);
    }
  }

  async function handleDownload(modelId: string) {
    setErrorMsg(null);
    setDownloads((prev) => ({
      ...prev,
      [modelId]: {
        modelId,
        progress: 0.02,
        statusText: "Starting download...",
        done: false,
        error: null,
      },
    }));
    try {
      await invoke("download_model", { modelId });
      await refreshInstalled();
      await updateSettings({ selectedModelId: modelId, engineMode: "tinyasr" });
    } catch (err) {
      setErrorMsg(typeof err === "string" ? err : String(err));
    }
  }

  async function handleDelete(modelId: string) {
    setErrorMsg(null);
    try {
      await invoke("delete_model", { modelId });
      await refreshInstalled();
    } catch (err) {
      setErrorMsg(typeof err === "string" ? err : String(err));
    }
  }

  async function copyText(text: string) {
    const clean = text.trim();
    if (!clean) return;
    await navigator.clipboard.writeText(clean).catch(() => {});
    setCopiedFlag(true);
    window.setTimeout(() => setCopiedFlag(false), 1400);
  }

  async function handleRequestMic() {
    setErrorMsg(null);
    await invoke("request_mic_permission").catch(() => {});
    await refreshPermissions();
  }

  async function handleRequestAccessibility() {
    setErrorMsg(null);
    await invoke("request_accessibility_permission").catch(() => {});
    await refreshPermissions();
  }

  async function openMicSettings() {
    await invoke("open_mic_settings").catch(() => {});
  }

  async function openAccessibilitySettings() {
    await invoke("open_accessibility_settings").catch(() => {});
  }

  async function testOverlay() {
    setErrorMsg(null);
    await invoke("trigger_overlay").catch(() => {});
  }

  const isRecording = status.state === "recording";
  const selectedInstalled = installedIds.has(settings.selectedModelId);
  const tinyAsrModels = MODEL_CATALOG.filter((m) => m.arch === "tinyasr");
  const micGranted = !permissions || permissions.microphone === "granted";
  const accessibilityGranted = !permissions || permissions.accessibility;
  const needsPermissions = Boolean(
    permissions && (!micGranted || !accessibilityGranted),
  );

  return (
    <main className="app" dir={uiLang === "fa" ? "rtl" : "ltr"}>
      <header className="header" dir="ltr">
        <div className="brand">
          <span className={`brand-dot${isRecording ? " recording" : ""}`} />
          <h1>Yazdum</h1>
        </div>
        <div className="header-right">
          <span className="badge badge-offline">{t.offlineBadge}</span>
          <button
            type="button"
            className="lang-toggle"
            onClick={() => switchUiLang(uiLang === "fa" ? "en" : "fa")}
            title="Switch interface language"
          >
            {uiLang === "fa" ? "EN" : "فارسی"}
          </button>
        </div>
      </header>

      {errorMsg && <p className="error-text">{errorMsg}</p>}

      {needsPermissions && permissions && (
        <section className="card">
          <div className="card-head">
            <span className="card-title">{t.permsTitle}</span>
            <span className="step-pill warn">{t.permsWarn}</span>
          </div>
          <p className="note">{t.permsDesc}</p>
          <div className="perm-list">
            <div className="perm-row">
              <div>
                <div className="perm-title">{t.micTitle}</div>
                <div className="perm-desc">{t.micDesc}</div>
              </div>
              {micGranted ? (
                <span className="step-pill done">{t.granted}</span>
              ) : (
                <button type="button" className="btn btn-primary" onClick={handleRequestMic}>
                  {permissions.microphone === "denied" ? t.openSettings : t.grantAccess}
                </button>
              )}
            </div>

            <div className="perm-row">
              <div>
                <div className="perm-title">{t.a11yTitle}</div>
                <div className="perm-desc">{t.a11yDesc}</div>
              </div>
              {accessibilityGranted ? (
                <span className="step-pill done">{t.granted}</span>
              ) : (
                <button
                  type="button"
                  className="btn btn-primary"
                  onClick={handleRequestAccessibility}
                >
                  {t.enable}
                </button>
              )}
            </div>
          </div>
        </section>
      )}

      {/* Step 1: Test Mic & Live Dictation */}
      <section className="card">
        <div className="card-head">
          <span className="card-title">{t.step1Title}</span>
          <span className={`step-pill${selectedInstalled ? " done" : ""}`}>
            {isRecording ? t.recording : selectedInstalled ? t.ready : t.needsModel}
          </span>
        </div>

        <div className="row">
          <div className="actions-row">
            <select
              className="select"
              value={settings.languageCode}
              onChange={(e) => updateSettings({ languageCode: e.target.value })}
            >
              {LANGUAGE_CATALOG.map((lang) => (
                <option key={lang.code || "auto"} value={lang.code}>
                  {lang.label}
                </option>
              ))}
            </select>
            <button type="button" className="btn" onClick={openMicSettings}>
              {t.micPermBtn}
            </button>
          </div>

          <div className="actions-row">
            {editableText.trim() && !isRecording && (
              <>
                <button type="button" className="btn" onClick={() => copyText(editableText)}>
                  {copiedFlag ? t.copied : t.copyText}
                </button>
                <button
                  type="button"
                  className="btn"
                  onClick={() => {
                    setStatus(EMPTY_STATUS);
                    setEditableText("");
                  }}
                >
                  {t.clear}
                </button>
              </>
            )}
            <button
              type="button"
              className={`btn ${isRecording ? "btn-danger" : "btn-primary"}`}
              disabled={busy || (!isRecording && !selectedInstalled)}
              onClick={toggleDictation}
            >
              {busy ? "..." : isRecording ? t.stop : t.startTest}
            </button>
          </div>
        </div>

        <div className="meter-track" title="Live microphone level">
          <div
            className="meter-fill"
            style={{ width: `${Math.round(micLevel * 100)}%` }}
          />
        </div>

        {isRecording ? (
          <div className="transcript-box" dir="auto">
            {status.committedText || status.previewText ? (
              <>
                <span>{status.committedText}</span>
                {status.committedText && status.previewText ? " " : ""}
                {status.previewText && (
                  <span className="transcript-preview">{status.previewText}</span>
                )}
              </>
            ) : (
              <span className="transcript-placeholder">{t.recording}...</span>
            )}
          </div>
        ) : (
          <textarea
            className="transcript-box transcript-editor"
            dir="auto"
            value={editableText}
            onChange={(e) => setEditableText(e.target.value)}
            placeholder={selectedInstalled ? t.placeholderReady : t.placeholderNoModel}
            rows={4}
          />
        )}
      </section>

      {/* Step 2: Global Shortcut */}
      <section className="card">
        <div className="card-head">
          <span className="card-title">{t.step2Title}</span>
          <span className="step-pill done">{t.active}</span>
        </div>

        <div className="row">
          <div className={`shortcut-box${capturingHotkey ? " recording" : ""}`} dir="ltr">
            {capturingHotkey ? t.pressKeys : settings.hotkey}
          </div>
          <button
            type="button"
            className={`btn ${capturingHotkey ? "btn-danger" : "btn-primary"}`}
            onClick={() => setCapturingHotkey((v) => !v)}
          >
            {capturingHotkey ? t.cancel : t.recordHotkey}
          </button>
        </div>

        <div className="actions-row">
          {HOTKEY_PRESETS.map((preset) => (
            <button
              key={preset.value}
              type="button"
              className="btn"
              onClick={() => applyHotkey(preset.value)}
            >
              {preset.label}
            </button>
          ))}
        </div>

        <div className="actions-row">
          <button type="button" className="btn btn-primary" onClick={testOverlay}>
            {t.testOverlay}
          </button>
          <button type="button" className="btn" onClick={openAccessibilitySettings}>
            {t.a11yPermBtn}
          </button>
        </div>

        {hotkeyMessage && <p className="info-text">{hotkeyMessage}</p>}
        <p className="note">{t.shortcutNote}</p>
      </section>

      {/* Step 3: Offline Models */}
      <section className="card">
        <div className="card-head">
          <span className="card-title">{t.step3Title}</span>
          <span className={`step-pill${selectedInstalled ? " done" : ""}`}>
            {t.modelsInstalled(installedIds.size)}
          </span>
        </div>

        <div className="model-list">
          {tinyAsrModels.map((model) => {
            const selected = settings.selectedModelId === model.id;
            const installed = installedIds.has(model.id);
            const dl = downloads[model.id];
            const downloading = dl && !dl.done;

            return (
              <div
                key={model.id}
                className={`model-item${selected ? " selected" : ""}`}
              >
                <div
                  className="model-main"
                  onClick={() => {
                    updateSettings({
                      selectedModelId: model.id,
                      engineMode: "tinyasr",
                    });
                  }}
                >
                  <div className="model-name">
                    <span>{model.displayName}</span>
                    <span className={`model-badge${installed ? "" : " muted"}`}>
                      {installed ? (selected ? t.selected : t.installed) : model.badge}
                    </span>
                  </div>
                  <div className="model-desc">{model.description}</div>
                  {downloading && (
                    <>
                      <div className="progress-track">
                        <div
                          className="progress-fill"
                          style={{ width: `${Math.round(dl.progress * 100)}%` }}
                        />
                      </div>
                      <div className="note">{dl.statusText}</div>
                    </>
                  )}
                </div>

                <div className="model-actions">
                  {!installed && (
                    <button
                      type="button"
                      className="btn btn-primary"
                      disabled={Boolean(downloading)}
                      onClick={() => handleDownload(model.id)}
                    >
                      {downloading ? "..." : t.download}
                    </button>
                  )}
                  {installed && !selected && (
                    <button
                      type="button"
                      className="btn"
                      onClick={() =>
                        updateSettings({
                          selectedModelId: model.id,
                          engineMode: "tinyasr",
                        })
                      }
                    >
                      {t.select}
                    </button>
                  )}
                  {installed && (
                    <button
                      type="button"
                      className="btn"
                      disabled={isRecording}
                      onClick={() => handleDelete(model.id)}
                    >
                      {t.delete}
                    </button>
                  )}
                </div>
              </div>
            );
          })}
        </div>
      </section>

      {/* Step 4: Local Dictation History */}
      <section className="card">
        <div className="card-head">
          <span className="card-title">{t.historyTitle}</span>
          {history.length > 0 && (
            <button
              type="button"
              className="btn"
              onClick={() => {
                setHistory([]);
                saveHistory([]);
              }}
            >
              {t.clearHistory}
            </button>
          )}
        </div>

        {history.length === 0 ? (
          <p className="note">{t.historyEmpty}</p>
        ) : (
          <div className="history-list">
            {history.slice(0, 6).map((item) => (
              <div key={item.id} className="history-item">
                <p
                  className="history-text"
                  dir="auto"
                  onClick={() => setEditableText(item.text)}
                >
                  {item.text}
                </p>
                <button
                  type="button"
                  className="btn"
                  onClick={() => copyText(item.text)}
                >
                  {t.copyText}
                </button>
              </div>
            ))}
          </div>
        )}
      </section>
    </main>
  );
}
