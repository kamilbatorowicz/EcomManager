import { statusInfo } from './format.js'

export default function StatusChip({ status }) {
  const [label, tone] = statusInfo(status)
  return <span className={`status status-${tone}`}>{label}</span>
}
