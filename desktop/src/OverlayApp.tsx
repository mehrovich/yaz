import { useEffect, useRef, useState } from "react";
import { invoke } from "@tauri-apps/api/core";
import { listen } from "@tauri-apps/api/event";
import type { DictationStatus } from "./types";

const EMPTY: DictationStatus = {
  state: "idle",
  committedText: "",
  previewText: "",
  fullText: "",
  lastError: null,
};

const BAR_WEIGHTS = [0.35, 0.62, 0.88, 1.0, 0.92, 0.72, 0.5, 0.82, 0.42];

export default function OverlayApp() {
  const [status, setStatus] = useState<DictationStatus>(EMPTY);
  const actionPendingRef = useRef(false);
  const targetLevelRef = useRef(0);
  const smoothLevelRef = useRef(0);
  const barRefs = useRef<(HTMLSpanElement | null)[]>([]);

  useEffect(() => {
    document.documentElement.classList.add("overlay-mode");
    document.body.classList.add("overlay-mode");

    const unlistenDictation = listen<DictationStatus>("dictation-update", (event) => {
      if (event.payload.state === "recording") {
        actionPendingRef.current = false;
      } else {
        targetLevelRef.current = 0;
      }
      setStatus(event.payload);
    });

    const unlistenMic = listen<number>("mic-level", (event) => {
      targetLevelRef.current = Math.max(0, Math.min(1, event.payload));
    });

    // Smooth 60fps DOM animation via rAF without triggering React re-renders
    let rafId = 0;
    let phase = 0;
    const animate = () => {
      phase += 0.14;
      const target = targetLevelRef.current;
      const current = smoothLevelRef.current;
      const next = target > current
        ? current * 0.45 + target * 0.55
        : current * 0.8 + target * 0.2;
      smoothLevelRef.current = next;

      for (let i = 0; i < BAR_WEIGHTS.length; i++) {
        const el = barRefs.current[i];
        if (!el) continue;
        const wave = 0.75 + 0.25 * Math.sin(phase + i * 0.7);
        const h = Math.max(4, Math.min(22, 4 + next * 20 * BAR_WEIGHTS[i] * wave));
        el.style.height = `${h.toFixed(1)}px`;
      }
      rafId = requestAnimationFrame(animate);
    };
    rafId = requestAnimationFrame(animate);

    return () => {
      cancelAnimationFrame(rafId);
      document.documentElement.classList.remove("overlay-mode");
      document.body.classList.remove("overlay-mode");
      unlistenDictation.then((fn) => fn()).catch(() => {});
      unlistenMic.then((fn) => fn()).catch(() => {});
    };
  }, []);

  async function handleCancel() {
    if (actionPendingRef.current) return;
    actionPendingRef.current = true;
    targetLevelRef.current = 0;
    setStatus(EMPTY);
    await invoke("cancel_dictation").catch(() => {});
  }

  async function handleFinish() {
    if (actionPendingRef.current) return;
    actionPendingRef.current = true;
    targetLevelRef.current = 0;
    setStatus(EMPTY);
    await invoke("finish_and_paste").catch(() => {});
  }

  const hasText = Boolean(status.committedText || status.previewText);

  return (
    <div className="overlay-shell">
      <div className="overlay-pill">
        <div className="overlay-top">
          <div className="overlay-status">
            <span className="overlay-dot" />
            <div className="overlay-bars" aria-hidden="true">
              {BAR_WEIGHTS.map((_, idx) => (
                <span
                  key={idx}
                  ref={(el) => {
                    barRefs.current[idx] = el;
                  }}
                  className="overlay-bar"
                  style={{ height: "4px" }}
                />
              ))}
            </div>
          </div>

          <div className="overlay-actions">
            <button
              type="button"
              className="overlay-btn overlay-cancel"
              onMouseDown={(e) => {
                e.preventDefault();
                handleCancel();
              }}
              title="Cancel (discard)"
            >
              ✕
            </button>
            <button
              type="button"
              className="overlay-btn overlay-done"
              onMouseDown={(e) => {
                e.preventDefault();
                handleFinish();
              }}
              title="Stop & Paste"
            >
              ✓
            </button>
          </div>
        </div>

        <div className="overlay-transcript" dir="auto">
          {hasText ? (
            <>
              <span>{status.committedText}</span>
              {status.committedText && status.previewText ? " " : ""}
              {status.previewText && (
                <span className="transcript-preview">{status.previewText}</span>
              )}
            </>
          ) : (
            <span className="overlay-placeholder">در حال گوش دادن...</span>
          )}
        </div>
      </div>
    </div>
  );
}
