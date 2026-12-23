import { Slot } from '@radix-ui/react-slot'
import { cva, type VariantProps } from 'class-variance-authority'
import type { ButtonHTMLAttributes } from 'react'
import { cn } from '../../lib/utils'

const buttonVariants = cva(
  'inline-flex items-center justify-center gap-2 rounded-lg text-sm font-semibold transition-colors focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-[#c65b0a] disabled:pointer-events-none disabled:opacity-50',
  {
    variants: {
      variant: {
        primary: 'bg-[#211b18] text-white hover:bg-[#59331c]',
        outline: 'border border-[#e2d6ca] bg-white text-[#30251e] hover:bg-[#fff4e8]',
        ghost: 'text-[#65442e] hover:bg-[#ffead6]',
      },
      size: { default: 'min-h-10 px-4', sm: 'min-h-9 px-3', icon: 'size-10' },
    },
    defaultVariants: { variant: 'primary', size: 'default' },
  },
)

type ButtonProps = ButtonHTMLAttributes<HTMLButtonElement> & VariantProps<typeof buttonVariants> & {
  asChild?: boolean
}

export function Button({ className, variant, size, asChild, ...props }: ButtonProps) {
  const Component = asChild ? Slot : 'button'
  return <Component className={cn(buttonVariants({ variant, size }), className)} {...props} />
}
