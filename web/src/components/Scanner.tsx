import { useEffect, useRef, useState } from "react";
import jsQR from "jsqr";
import { Camera, ClipboardPaste, ImageUp } from "lucide-react";

interface Detector {
  detect(src: CanvasImageSource): Promise<{ rawValue: string }[]>;
}

function makeDetector(): Detector | null {
  const BD = (globalThis as unknown as { BarcodeDetector?: new (o: object) => Detector }).BarcodeDetector;
  try {
    return BD ? new BD({ formats: ["qr_code"] }) : null;
  } catch {
    return null;
  }
}

async function decodeCanvas(canvas: HTMLCanvasElement | OffscreenCanvas, detector: Detector | null) {
  if (detector) {
    try {
      const hits = await detector.detect(canvas as CanvasImageSource);
      if (hits[0]?.rawValue) return hits[0].rawValue;
    } catch {
      /* fall through to jsQR */
    }
  }
  const ctx = canvas.getContext("2d") as CanvasRenderingContext2D;
  const img = ctx.getImageData(0, 0, canvas.width, canvas.height);
  return jsQR(img.data, img.width, img.height)?.data ?? null;
}

/** Reads a QR code from the camera, a photo, or pasted text. Everything runs locally. */
export function Scanner({ onResult, hint }: { onResult: (text: string) => void; hint: string }) {
  const video = useRef<HTMLVideoElement>(null);
  const [camOn, setCamOn] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [paste, setPaste] = useState("");

  useEffect(() => {
    if (!camOn) return;
    let stream: MediaStream | null = null;
    let raf = 0;
    let stopped = false;
    const detector = makeDetector();
    const canvas = document.createElement("canvas");

    (async () => {
      try {
        stream = await navigator.mediaDevices.getUserMedia({ video: { facingMode: "environment" }, audio: false });
        if (!video.current || stopped) return;
        video.current.srcObject = stream;
        await video.current.play();
        const tick = async () => {
          if (stopped || !video.current) return;
          const v = video.current;
          if (v.videoWidth) {
            canvas.width = v.videoWidth;
            canvas.height = v.videoHeight;
            canvas.getContext("2d", { willReadFrequently: true })!.drawImage(v, 0, 0);
            const text = await decodeCanvas(canvas, detector);
            if (text) {
              stopped = true;
              setCamOn(false);
              onResult(text);
              return;
            }
          }
          raf = requestAnimationFrame(tick);
        };
        tick();
      } catch {
        setError("Camera blocked. Allow camera access, or upload a photo of the QR instead.");
        setCamOn(false);
      }
    })();

    return () => {
      stopped = true;
      cancelAnimationFrame(raf);
      stream?.getTracks().forEach((t) => t.stop());
    };
  }, [camOn, onResult]);

  async function fromFile(file: File) {
    const bmp = await createImageBitmap(file);
    const canvas = document.createElement("canvas");
    canvas.width = bmp.width;
    canvas.height = bmp.height;
    canvas.getContext("2d", { willReadFrequently: true })!.drawImage(bmp, 0, 0);
    const text = await decodeCanvas(canvas, makeDetector());
    if (text) onResult(text);
    else setError("No QR code found in that photo. Try a closer, sharper shot.");
  }

  return (
    <div className="space-y-3">
      <div className="relative aspect-square w-full overflow-hidden rounded-xl bg-text/90">
        {camOn ? (
          <video ref={video} className="h-full w-full object-cover" muted playsInline />
        ) : (
          <button
            className="flex h-full w-full flex-col items-center justify-center gap-3 text-white/90"
            onClick={() => {
              setError(null);
              setCamOn(true);
            }}
          >
            <Camera size={40} aria-hidden />
            <span className="text-lg font-bold">Open camera</span>
            <span className="max-w-[16rem] text-center text-[15px] text-white/70">{hint}</span>
          </button>
        )}
        {camOn && <div className="pointer-events-none absolute inset-[18%] rounded-2xl border-4 border-white/80" />}
      </div>

      {error && <p className="text-[15px] text-stamp">{error}</p>}

      <div className="flex gap-2">
        <label className="btn btn-quiet flex-1 cursor-pointer">
          <ImageUp size={18} aria-hidden /> Upload photo
          <input type="file" accept="image/*" className="sr-only" onChange={(e) => e.target.files?.[0] && fromFile(e.target.files[0])} />
        </label>
      </div>
      <form
        className="flex gap-2"
        onSubmit={(e) => {
          e.preventDefault();
          if (paste.trim()) onResult(paste.trim());
        }}
      >
        <input
          className="field flex-1 text-[15px]"
          placeholder="Or paste a voucher code"
          value={paste}
          onChange={(e) => setPaste(e.target.value)}
          aria-label="Voucher code"
        />
        <button className="btn btn-quiet px-3" aria-label="Use pasted code" disabled={!paste.trim()}>
          <ClipboardPaste size={18} aria-hidden />
        </button>
      </form>
    </div>
  );
}
