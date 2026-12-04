import qrcode from 'qrcode-generator'
import { useMemo } from 'react'

/** A QR code drawn as one SVG path (no image, no innerHTML), dark on white so phone cameras read it. */
export function QrCode({ value, size = 184, label }: { value: string; size?: number; label: string }) {
  const { d, n } = useMemo(() => {
    const qr = qrcode(0, 'M')
    qr.addData(value)
    qr.make()
    const n = qr.getModuleCount()
    let d = ''
    for (let r = 0; r < n; r++) for (let c = 0; c < n; c++) if (qr.isDark(r, c)) d += `M${c} ${r}h1v1h-1z`
    return { d, n }
  }, [value])
  const quiet = 4 // the margin the standard asks for
  return (
    <svg className="qr" width={size} height={size} viewBox={`${-quiet} ${-quiet} ${n + quiet * 2} ${n + quiet * 2}`}
      role="img" aria-label={label} shapeRendering="crispEdges">
      <rect x={-quiet} y={-quiet} width={n + quiet * 2} height={n + quiet * 2} fill="#fff" />
      <path d={d} fill="#000" />
    </svg>
  )
}
