"use client"
// rjxiaofj · GoodJob · https://github.com/rjxiaofj/GoodJob
import { ReactNode } from 'react'

export default function ContentArea({ children }: { children: ReactNode }) {
  return (
    // min-w-0 与 overflow-x-hidden 确保子页面内容不会撑破主内容区产生整页横向滚动条
    <main className="ml-64 min-h-screen min-w-0 flex-1 overflow-x-hidden bg-background">
      <div className="mx-auto w-full max-w-[1400px] min-w-0 px-5 py-6 lg:px-8 lg:py-7">
        {children}
      </div>
    </main>
  )
}
