/** UI 发图进度类型 — 实际发图走主进程 ble:sendImage */

export type SendProgress =
  | { phase: 'idle' }
  | { phase: 'upload'; sent: number; total: number }
  | { phase: 'mesh'; rxCount: number; total: number; meshPhase: number }
  | { phase: 'done'; success: boolean; message: string }
