type Props = { className?: string }

/** 简易 Mesh 网关图标（SVG，无需外部 png 资源） */
export default function MeshIcon({ className = 'h-8 w-8' }: Props) {
  return (
    <svg className={className} viewBox="0 0 48 48" fill="none" xmlns="http://www.w3.org/2000/svg" aria-hidden>
      <rect x="4" y="4" width="40" height="40" rx="10" fill="#2563eb" fillOpacity="0.12" />
      <circle cx="24" cy="24" r="6" fill="#2563eb" />
      <circle cx="12" cy="14" r="4" fill="#6366f1" />
      <circle cx="36" cy="14" r="4" fill="#6366f1" />
      <circle cx="12" cy="34" r="4" fill="#6366f1" />
      <circle cx="36" cy="34" r="4" fill="#6366f1" />
      <line x1="24" y1="24" x2="12" y2="14" stroke="#2563eb" strokeWidth="1.5" strokeOpacity="0.5" />
      <line x1="24" y1="24" x2="36" y2="14" stroke="#2563eb" strokeWidth="1.5" strokeOpacity="0.5" />
      <line x1="24" y1="24" x2="12" y2="34" stroke="#2563eb" strokeWidth="1.5" strokeOpacity="0.5" />
      <line x1="24" y1="24" x2="36" y2="34" stroke="#2563eb" strokeWidth="1.5" strokeOpacity="0.5" />
    </svg>
  )
}
