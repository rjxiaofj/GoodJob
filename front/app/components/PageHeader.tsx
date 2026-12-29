"use client"
// rjxiaofj · GoodJob · https://github.com/rjxiaofj/GoodJob

import type { ReactNode } from "react"

/** 支持品牌色的招聘平台标识 */
export type BrandKey = "boss" | "zhilian" | "job51" | "liepin"

/**
 * 品牌色映射表
 * badge: 左侧图标徽章的高饱和度渐变底色
 * 页头不再绘制顶部彩色细条，保持黑白灰极简基调。
 */
const BRAND_STYLES: Record<BrandKey, { badge: string }> = {
  boss: {
    badge: "from-[#00BEBD] to-[#009998]",
  },
  zhilian: {
    badge: "from-[#2563EB] to-[#1D4ED8]",
  },
  job51: {
    badge: "from-[#FF6000] to-[#EA580C]",
  },
  liepin: {
    badge: "from-[#E53935] to-[#F97316]",
  },
}

/**
 * 页面头部组件
 * - 传入 brand 时，仅使用对应招聘平台的品牌色图标徽章做点睛装饰，
 *   页面其余区域依旧保持黑白极简。
 * - subtitle 仅作兼容保留，新页面不再传入多余说明文字。
 */
export default function PageHeader({
  icon,
  title,
  subtitle,
  actions,
  brand,
}: {
  icon?: ReactNode
  title: string
  subtitle?: string
  actions?: ReactNode
  brand?: BrandKey
}) {
  const brandStyle = brand ? BRAND_STYLES[brand] : null

  return (
    <div className="relative mb-8 border-b border-border/80 pb-5">
      <div className="flex flex-col gap-4 sm:flex-row sm:items-center sm:justify-between">
        <div className="flex min-w-0 items-center gap-3.5">
          {icon && (
            <div
              className={`flex h-10 w-10 shrink-0 items-center justify-center overflow-hidden rounded-lg border ${
                brandStyle
                  ? `border-transparent bg-gradient-to-br ${brandStyle.badge} text-white shadow-sm`
                  : "border-border bg-card text-muted-foreground"
              }`}
            >
              {brandStyle ? (
                <span className="flex h-full w-full items-center justify-center [&>img]:h-full [&>img]:w-full [&>img]:object-cover">
                  {icon}
                </span>
              ) : (
                <span className="flex items-center justify-center [&>svg]:h-5 [&>svg]:w-5 [&>svg]:shrink-0">
                  {icon}
                </span>
              )}
            </div>
          )}
          <div className="min-w-0">
            <h1 className="truncate text-xl font-semibold tracking-tight text-foreground">
              {title}
            </h1>
            {subtitle && (
              <p className="mt-1 text-sm text-muted-foreground">{subtitle}</p>
            )}
          </div>
        </div>
        {actions && (
          <div className="flex flex-wrap items-center gap-2 sm:justify-end">
            {actions}
          </div>
        )}
      </div>
    </div>
  )
}
