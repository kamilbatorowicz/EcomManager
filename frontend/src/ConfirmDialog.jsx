import { useCallback, useEffect, useRef, useState } from 'react'

/**
 * Własne okno potwierdzenia zamiast window.confirm.
 * const [confirm, confirmDialog] = useConfirm()
 * if (!(await confirm({ title, message, confirmLabel, danger }))) return
 * ... a w JSX: {confirmDialog}
 */
export function useConfirm() {
  const [request, setRequest] = useState(null)

  const confirm = useCallback((options) => new Promise((resolve) => {
    setRequest({ ...options, resolve })
  }), [])

  const close = (answer) => {
    request?.resolve(answer)
    setRequest(null)
  }

  return [confirm, request && <ConfirmDialog key="confirm" {...request} onAnswer={close} />]
}

function ConfirmDialog({ title, message, details, confirmLabel = 'Potwierdź', cancelLabel = 'Anuluj', danger = false, onAnswer }) {
  const ref = useRef(null)

  useEffect(() => {
    const dialog = ref.current
    if (dialog && !dialog.open) dialog.showModal()
  }, [])

  return (
    <dialog ref={ref} className="confirm-dialog" aria-labelledby="confirm-title" aria-describedby="confirm-message"
      onCancel={(e) => { e.preventDefault(); onAnswer(false) }}
      onClick={(e) => { if (e.target === ref.current) onAnswer(false) }}>
      <div className={`confirm-icon ${danger ? 'danger' : ''}`} aria-hidden="true">{danger ? '!' : '?'}</div>
      <div className="confirm-body">
        <h3 id="confirm-title">{title}</h3>
        <p id="confirm-message">{message}</p>
        {details && <p className="confirm-details muted">{details}</p>}
      </div>
      <div className="confirm-actions">
        <button type="button" className="btn" autoFocus onClick={() => onAnswer(false)}>{cancelLabel}</button>
        <button type="button" className={`btn ${danger ? 'btn-danger' : 'btn-primary'}`} onClick={() => onAnswer(true)}>{confirmLabel}</button>
      </div>
    </dialog>
  )
}
