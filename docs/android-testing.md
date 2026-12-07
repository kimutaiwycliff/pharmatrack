# Android 2.0 device test script

Run on **one phone and one tablet** before rollout stage 1 (docs/android-cutover.md).
Printers and scanners: docs/hardware-testing.md. Tick each row on both devices.
"Offline" means flight mode.

## A. Update from 1.x (do this first, on a phone already running 1.x)

- [ ] On 1.x, open a shift and make 3 sales in flight mode. One of them is M-Pesa with a manual code. Don't sync.
- [ ] Add one refused sale if you can (e.g. oversell a product on another till). It shows in Sync → Needs attention.
- [ ] Install 2.0 over it (bridge card, or the APK from the beta channel).
- [ ] 2.0 opens without asking anyone to sign in or register again. The same staff member is selling. The shift is still open with the same float and cash.
- [ ] Sync screen: the 3 sales are waiting and the refused one is under Needs attention. Turn the internet on: the 3 upload and appear on the web with the **same receipt numbers**.
- [ ] The next sale's receipt number continues the sequence, with no repeat.
- [ ] Printer settings, payment methods and the product list carried over. Search works offline straight away.
- [ ] PIN switch works offline for another staff member, and PIN lockouts are kept.

## B. Start, sign-in, device

- [ ] Cold start → "Checking everything" → the right home screen for owner / manager / pharmacist / cashier
- [ ] Email + password with Turnstile. Google sign-in. PIN sign-in. Forgot password opens the web reset.
- [ ] Device approval: blocked sign-in → code → approve here with your PIN, and remotely from Settings → Devices
- [ ] Subscription gate on an expired tenant. The menu only shows what the role and plan allow.
- [ ] Sign out works offline and keeps the till registered

## C. Selling (offline unless stated)

- [ ] Clock in (float), clock out (closing cash, variance), shift summary
- [ ] Search by name, brand and barcode. Quick-add. Camera scan incl. GS1 DataMatrix. USB/Bluetooth wedge scanner.
- [ ] Cart: quantity, packs/units, discount capped by max discount, no overselling past this phone's stock
- [ ] Cash (change), card, split, on credit (customer phone), M-Pesa STK *(online)*, M-Pesa manual code *(offline → shows in Sync issues to confirm)*
- [ ] Receipt: on screen, print (58/80 mm), reprint, WhatsApp, **PDF share**
- [ ] Sales history: this phone's sales (offline) and every till's sales *(online)*, with reprint and PDF
- [ ] 21:00 banner, **22:00 and 23:30 "Sync before midnight" notifications** while sales wait; after midnight the till locks; manager PIN unlock until 12:00
- [ ] The first run on Android 13+ asks for notifications once

## D. Stock and catalogue *(online)*

- [ ] Inventory: filters, search, summary. Batches, edit batch, adjust stock with reason. Stock card.
- [ ] Receive stock: scan with GS1 fill, new product inline, supplier invoice number
- [ ] Stock take: count offline, autosave, review, post
- [ ] Products: new/edit, pack sizes, delete/deactivate. Categories. Suppliers. Drug catalog seed/unseed.
- [ ] Product photo: choose from gallery, take with the camera, remove. The thumbnail shows in the product list.
- [ ] Sell in smaller units: strip → 10 capsules. Stock ×10, price ÷10, the strip stays as a pack size. Not offered for controlled products.
- [ ] Barcode labels: the label-printer layout prints at the pharmacy's label size, the A4 sheet prints on an office printer, Share PDF works. The labels scan back at the POS.
- [ ] Bulk import: the website's .xlsx template, a messy .xlsx from another system (title rows, "KES 1,200", "Mar-27"), and a CSV. Columns are matched and can be changed by hand. Server check, then import.
- [ ] Purchases: restock planner ("I'll pick" + search), order, WhatsApp/email to the supplier, receive with short supply / extras / bonus, invoices

## E. Clinical *(online)*

- [ ] Appointments: Today / Upcoming / Past, status actions, book, reschedule, next-dose prompt for a repeating service
- [ ] Clients to call: call, WhatsApp, called / no answer, undo. **07:30 notification** the next morning.
- [ ] Patients: edit allergies. Prescriptions: allergy warning while typing; a severe interaction asks to confirm on save.

## F. Management *(online)*

- [ ] Dashboard: today, payment mix, 7 days, best sellers, stock alerts. Branch switch. The setup guide on a new pharmacy (each step's button opens the right screen; Hide). The clients-to-call card.
- [ ] Reports: sales / profit / stock (filters) / stock value (owner). Periods. **Export CSV** opens the share sheet; the file opens in Sheets.
- [ ] Shift history; close another till's open shift
- [ ] Debtors: record a cash repayment (it shows in the shift's drawer count), M-Pesa repayment, write-off
- [ ] Staff: invite, role, branch, phone, PIN, password, suspend, restore, remove. Roles & permissions (owner).
- [ ] Sync issues: open/resolved, resolve with a note
- [ ] Settings: profile / PIN / password, pharmacy details, branches, ways to pay, receipt text, devices + lock, billing (Paystack opens in the browser; "I've paid" code), Early updates switch

## G. Updates

- [ ] With Early updates on, a beta release is offered; with it off, only stable
- [ ] The update downloads, the checksum passes, Android asks to confirm, and the app restarts on the new version with data intact

## H. Accessibility

- [ ] TalkBack: every icon button says what it does. Each on/off switch says its label. The POS can complete a cash sale by touch exploration.
- [ ] Largest font size and display size: nothing is cut off on the POS, payment sheet or receipt. Every row of Settings is reachable.
- [ ] Dark theme: badges, charts and the receipt preview stay readable.
