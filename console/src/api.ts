export type Keys = { customer?: string; analyst?: string; admin?: string }
export type Payment = {
  id: string; fromAccount: number; toAccount: number; amount: number; description: string
  beneficiary: string | null; state: string; riskScore: number | null; model: string | null
  reasons: { feature: string; why: string; weight: number }[]; createdAt: string; attempts: number
}
export type Audit = {
  ok: boolean; sumOfBalances: number; driftedAccounts: number; wrongReservations: number
  unbalancedPayments: number; editedPayments: number; brokenSeal: number | null; sealedItems: number; head: string
}
export type Graph = { nodes: { id: number; name: string; kind: string }[]; payments: Payment[] }

export async function call<T>(key: string | undefined, path: string, body?: unknown, method?: string): Promise<T> {
  const response = await fetch('/api' + path, {
    method: method ?? (body === undefined ? 'GET' : 'POST'),
    headers: { ...(key ? { Authorization: 'Bearer ' + key } : {}), 'Content-Type': 'application/json' },
    body: body === undefined ? undefined : JSON.stringify(body),
  })
  const text = await response.text()
  const data = text ? JSON.parse(text) : null
  if (!response.ok) throw new Error(data?.message ?? `${response.status} ${response.statusText}`)
  return data as T
}

export const rupees = (paise: number) =>
  new Intl.NumberFormat('en-IN', { style: 'currency', currency: 'INR', maximumFractionDigits: 0 }).format(paise / 100)

export type Overview = {
  states: { state: string; n: number }[]
  queues: { queued_events: number; delivered_events: number }
  money: { held_for_customers: number; accounts: number; on_hold: number }
  daily: { day: string; amount: number; n: number }[]
}
