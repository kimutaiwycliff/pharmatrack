import { requirePermissionPage } from "@/lib/auth/helpers"

// Debtors (ADR-026): customers who owe money from sales on credit.
export default async function DebtorsLayout({ children }: { children: React.ReactNode }) {
  await requirePermissionPage("credit.manage")
  return <>{children}</>
}
