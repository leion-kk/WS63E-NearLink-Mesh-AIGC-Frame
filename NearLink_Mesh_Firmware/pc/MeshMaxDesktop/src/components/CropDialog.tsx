import { useCallback, useEffect, useRef, useState } from 'react'
import { RotateCw } from 'lucide-react'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogFooter, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { Label } from '@/components/ui/label'
import { cn } from '@/lib/utils'

export type ResOption = { w: number; h: number; label: string }

interface Props {
  open: boolean
  image: HTMLImageElement | null
  options: ResOption[]
  initial: ResOption
  title?: string
  onClose: () => void
  onConfirm: (crop: { x: number; y: number; w: number; h: number }, res: ResOption) => void
}

export default function CropDialog({ open, image, options, initial, title, onClose, onConfirm }: Props) {
  const [res, setRes] = useState(initial)
  const [offset, setOffset] = useState({ x: 0, y: 0 })
  const [scale, setScale] = useState(1)
  const dragging = useRef(false)
  const last = useRef({ x: 0, y: 0 })
  const containerRef = useRef<HTMLDivElement>(null)

  useEffect(() => {
    if (open) {
      setRes(initial)
      setOffset({ x: 0, y: 0 })
      setScale(1)
    }
  }, [open, initial])

  const aspect = res.w / res.h

  const onPointerDown = useCallback((e: React.PointerEvent) => {
    dragging.current = true
    last.current = { x: e.clientX, y: e.clientY }
    ;(e.target as HTMLElement).setPointerCapture(e.pointerId)
  }, [])

  const onPointerMove = useCallback((e: React.PointerEvent) => {
    if (!dragging.current || !image) return
    const dx = e.clientX - last.current.x
    const dy = e.clientY - last.current.y
    last.current = { x: e.clientX, y: e.clientY }
    setOffset((o) => ({ x: o.x + dx, y: o.y + dy }))
  }, [image])

  const onPointerUp = useCallback(() => {
    dragging.current = false
  }, [])

  const handleConfirm = () => {
    if (!image || !containerRef.current) return
    const box = containerRef.current.getBoundingClientRect()
    const boxW = box.width
    const boxH = boxW / aspect
    const imgAspect = image.width / image.height
    let drawW = boxW * scale
    let drawH = drawW / imgAspect
    if (drawH < boxH * scale) {
      drawH = boxH * scale
      drawW = drawH * imgAspect
    }
    const cx = boxW / 2 + offset.x
    const cy = boxH / 2 + offset.y
    const left = cx - drawW / 2
    const top = cy - drawH / 2
    const sx = Math.max(0, (-left / drawW) * image.width)
    const sy = Math.max(0, (-top / drawH) * image.height)
    const sw = Math.min(image.width - sx, (boxW / drawW) * image.width)
    const sh = Math.min(image.height - sy, (boxH / drawH) * image.height)
    onConfirm({ x: Math.round(sx), y: Math.round(sy), w: Math.round(sw), h: Math.round(sh) }, res)
  }

  const swapLandscape = () => {
    setRes((r) => {
      const swapped = options.find((o) => o.w === r.h && o.h === r.w)
      return swapped ?? { w: r.h, h: r.w, label: `${r.h}×${r.w} 横` }
    })
  }

  return (
    <Dialog open={open} onOpenChange={(v) => !v && onClose()}>
      <DialogContent className="max-w-2xl">
        <DialogHeader>
          <DialogTitle>{title ?? '裁剪图片'}</DialogTitle>
        </DialogHeader>
        <div className="space-y-3">
          <div className="flex flex-wrap gap-2">
            {options.map((o) => (
              <Button
                key={o.label}
                size="sm"
                variant={res.label === o.label ? 'default' : 'outline'}
                onClick={() => setRes(o)}
              >
                {o.label}
              </Button>
            ))}
            <Button size="sm" variant="outline" onClick={swapLandscape}>
              <RotateCw className="mr-1 h-3 w-3" />
              横竖
            </Button>
          </div>
          <Label>拖动调整位置 · 缩放 {Math.round(scale * 100)}%</Label>
          <input
            type="range"
            min={0.5}
            max={2}
            step={0.05}
            value={scale}
            onChange={(e) => setScale(Number(e.target.value))}
            className="w-full"
          />
          <div
            ref={containerRef}
            className={cn(
              'relative mx-auto overflow-hidden rounded-lg border bg-muted',
              'touch-none select-none',
            )}
            style={{ width: '100%', maxWidth: 480, aspectRatio: `${res.w}/${res.h}` }}
            onPointerDown={onPointerDown}
            onPointerMove={onPointerMove}
            onPointerUp={onPointerUp}
            onPointerLeave={onPointerUp}
          >
            {image && (
              <img
                src={image.src}
                alt="crop"
                draggable={false}
                className="pointer-events-none absolute max-w-none"
                style={{
                  width: `${100 * scale}%`,
                  height: 'auto',
                  left: '50%',
                  top: '50%',
                  transform: `translate(calc(-50% + ${offset.x}px), calc(-50% + ${offset.y}px))`,
                }}
              />
            )}
            <div className="pointer-events-none absolute inset-0 ring-2 ring-primary ring-inset" />
          </div>
        </div>
        <DialogFooter>
          <Button variant="outline" onClick={onClose}>取消</Button>
          <Button onClick={handleConfirm}>下一步：预览</Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  )
}
