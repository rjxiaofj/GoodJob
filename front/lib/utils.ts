// rjxiaofj · GoodJob · https://github.com/rjxiaofj/GoodJob
import { clsx, type ClassValue } from "clsx"
import { twMerge } from "tailwind-merge"

export function cn(...inputs: ClassValue[]) {
  return twMerge(clsx(inputs))
}
