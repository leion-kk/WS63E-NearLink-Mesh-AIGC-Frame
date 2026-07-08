import nearlinkIconUrl from '../assets/nearlink-icon.png'

type Props = {
  className?: string
  inverted?: boolean
}

export default function NearLinkIcon({ className = 'h-5 w-5', inverted = false }: Props) {
  return (
    <img
      src={nearlinkIconUrl}
      alt=""
      className={`object-contain ${inverted ? 'brightness-0 invert' : ''} ${className}`}
      draggable={false}
    />
  )
}
