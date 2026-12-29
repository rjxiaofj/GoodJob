// rjxiaofj · GoodJob · https://github.com/rjxiaofj/GoodJob
import * as React from "react"
import { Slot } from "@radix-ui/react-slot"
import { cva, type VariantProps } from "class-variance-authority"

import { cn } from "@/lib/utils"

/**
 * Button 变体定义
 * 设计基调：黑白灰中性色为主，关键操作使用高饱和度实心色，
 * 四个招聘平台主操作使用对应品牌色渐变，悬停加深、点击微缩反馈。
 */
const buttonVariants = cva(
  "inline-flex items-center justify-center gap-2 whitespace-nowrap rounded-md text-sm font-medium transition-all duration-150 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring/40 focus-visible:ring-offset-1 focus-visible:ring-offset-background active:scale-[0.99] disabled:pointer-events-none disabled:opacity-50 disabled:active:scale-100 [&_svg]:pointer-events-none [&_svg]:size-4 [&_svg]:shrink-0",
  {
    variants: {
      variant: {
        /** 默认：高对比纯黑实心按钮，深色模式反转为纯白 */
        default:
          "bg-zinc-900 text-white shadow-sm hover:bg-zinc-800 dark:bg-zinc-100 dark:text-zinc-900 dark:hover:bg-zinc-200",
        /** 强调：高饱和度钴蓝实心按钮 */
        accent:
          "bg-blue-600 text-white shadow-sm hover:bg-blue-700",
        /** 成功：高饱和度翠绿实心按钮 */
        success:
          "bg-emerald-600 text-white shadow-sm hover:bg-emerald-700",
        /** 危险：高饱和度朱红实心按钮 */
        destructive:
          "bg-red-600 text-white shadow-sm hover:bg-red-700",
        /** 描边：中性色边框按钮 */
        outline:
          "border border-input bg-background text-foreground hover:bg-accent hover:text-accent-foreground",
        /** 次要：浅灰底按钮 */
        secondary:
          "bg-secondary text-secondary-foreground hover:bg-secondary/80",
        /** 幽灵：无边框按钮 */
        ghost: "text-foreground hover:bg-accent hover:text-accent-foreground",
        /** 链接：文字按钮 */
        link: "text-foreground underline-offset-4 hover:underline",
        /** Boss直聘品牌青绿渐变 */
        boss:
          "bg-gradient-to-r from-[#00BEBD] to-[#009998] text-white shadow-sm hover:from-[#00A8A7] hover:to-[#008281]",
        /** 智联招聘品牌亮蓝渐变 */
        zhilian:
          "bg-gradient-to-r from-[#2563EB] to-[#1D4ED8] text-white shadow-sm hover:from-[#1D4ED8] hover:to-[#1E40AF]",
        /** 51job 品牌活力橙渐变 */
        job51:
          "bg-gradient-to-r from-[#FF6000] to-[#EA580C] text-white shadow-sm hover:from-[#EA580C] hover:to-[#C2410C]",
        /** 猎聘品牌橘红渐变 */
        liepin:
          "bg-gradient-to-r from-[#E53935] to-[#F97316] text-white shadow-sm hover:from-[#C62828] hover:to-[#EA580C]",
      },
      size: {
        default: "h-9 px-4 py-2",
        sm: "h-8 rounded-md px-3 text-xs",
        lg: "h-10 rounded-md px-6",
        icon: "h-9 w-9",
      },
    },
    defaultVariants: {
      variant: "default",
      size: "default",
    },
  }
)

export interface ButtonProps
  extends React.ButtonHTMLAttributes<HTMLButtonElement>,
    VariantProps<typeof buttonVariants> {
  asChild?: boolean
}

const Button = React.forwardRef<HTMLButtonElement, ButtonProps>(
  ({ className, variant, size, asChild = false, ...props }, ref) => {
    const Comp = asChild ? Slot : "button"
    return (
      <Comp
        className={cn(buttonVariants({ variant, size, className }))}
        ref={ref}
        {...props}
      />
    )
  }
)
Button.displayName = "Button"

export { Button, buttonVariants }
