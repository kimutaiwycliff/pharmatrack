import "server-only"
import { and, eq } from "drizzle-orm"
import { branch, dbAdmin, org_settings } from "@pharmatrack/db"
import { paymentMethodsFrom, type PaymentMethodSettings } from "@pharmatrack/core"

/** The pharmacy's accepted payment methods (defaults when never set).
 *  A cashier-station pharmacy (ADR-021) has always been offered Card at the
 *  station, so until its owner saves a choice, its default keeps card on. */
export async function loadPaymentMethods(organizationId: string): Promise<PaymentMethodSettings> {
  const [row] = await dbAdmin().select({ settings: org_settings.settings }).from(org_settings)
    .where(eq(org_settings.organization_id, organizationId)).limit(1)
  const settings = row?.settings as Record<string, unknown> | undefined
  const methods = paymentMethodsFrom(settings)
  if (settings?.payment_methods != null) return methods
  const [station] = await dbAdmin().select({ id: branch.id }).from(branch)
    .where(and(eq(branch.organization_id, organizationId), eq(branch.cashier_station_enabled, true))).limit(1)
  return station ? { ...methods, card: true } : methods
}
