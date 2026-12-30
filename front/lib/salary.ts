// rjxiaofj · GoodJob · https://github.com/rjxiaofj/GoodJob
export type SalaryInfo = {
  minK: number
  maxK: number
  months: number
  medianK: number
  annualTotal: number
}

/**
 * 解析薪资字符串为月薪 K 区间与中位数（与后端 ZhilianService.parseSalary 口径一致）。
 * 支持：20-40K、10k-20k、1万-1.5万、1-1.5万/月、8千-1.2万、35-65K·16薪、
 * 200元/天、15-25万/年、10000-20000元/月 等；包含「面议」或无法解析时返回 undefined。
 */
export function parseSalary(raw?: string): SalaryInfo | undefined {
  if (!raw) return undefined
  const original = raw.trim()
  if (!original || original.includes('面议')) return undefined

  let s = original
    .replace(/[\s　]+/g, '')
    .replace(/[－—–]/g, '-')
    .replace(/[～~]/g, '-')
    .replace(/至|到/g, '-')
    .replace(/[0-9]{1,2}薪/g, '')
  const lower = s.toLowerCase()
  if (!s || !/\d/.test(s)) return undefined

  const monthsMatch = original.match(/([0-9]{1,2})\s*薪/)
  const months = monthsMatch && Number(monthsMatch[1]) > 0 ? Number(monthsMatch[1]) : 12

  const perDay = lower.includes('/天') || lower.includes('/日') || lower.includes('每天')
  const perYear = lower.includes('/年') || lower.includes('年薪') || lower.includes('每年')
  const hasWan = s.includes('万')
  const hasQian = s.includes('千')
  const hasK = lower.includes('k')
  const hasYuan = s.includes('元')

  const endpointToK = (value: number, unit?: string): number => {
    if (unit === '万') return perYear ? (value * 10) / 12 : value * 10
    if (unit === '千' || (unit && unit.toLowerCase() === 'k')) return perYear ? value / 12 : value
    if (unit === '元' || (!unit && (perDay || hasYuan))) {
      if (perDay) return (value * 21.75) / 1000
      if (perYear) return value / 12 / 1000
      return value / 1000
    }
    let factor = 1
    if (hasWan) factor = 10
    else if (hasQian || hasK) factor = 1
    else if (hasYuan || value > 200) factor = 1 / 1000
    return perYear ? (value * factor) / 12 : value * factor
  }

  const matches = [...s.matchAll(/(\d+(?:\.\d+)?)(万|千|[kK]|元)?/g)].slice(0, 2)
  if (!matches.length) return undefined
  const v1 = Number(matches[0][1])
  const v2 = matches.length > 1 ? Number(matches[1][1]) : v1
  let minKExact = endpointToK(v1, matches[0][2])
  let maxKExact = endpointToK(v2, matches[1] ? matches[1][2] : undefined)
  if (minKExact > maxKExact) {
    const tmp = minKExact
    minKExact = maxKExact
    maxKExact = tmp
  }

  const round2 = (n: number) => Math.round(n * 100) / 100
  const medianK = round2((minKExact + maxKExact) / 2)
  return {
    minK: round2(minKExact),
    maxK: round2(maxKExact),
    months,
    medianK,
    annualTotal: Math.round(medianK * 1000 * months),
  }
}
