import { useEffect, useRef } from "react";
import QR from "qrcode";

export function QRCode({ value, size = 280, label }: { value: string; size?: number; label: string }) {
  const ref = useRef<HTMLCanvasElement>(null);
  useEffect(() => {
    if (ref.current) {
      QR.toCanvas(ref.current, value, {
        width: size,
        margin: 2,
        errorCorrectionLevel: "M",
        color: { dark: "#1c3478", light: "#ffffff" },
      });
    }
  }, [value, size]);
  return <canvas ref={ref} role="img" aria-label={label} className="rounded-lg bg-white" style={{ width: size, height: size }} />;
}
