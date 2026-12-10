export interface Session { accessToken: string; tokenType: string; expiresIn: number; id: number; email: string; role: 'CUSTOMER' | 'ADMIN' }
export interface Product { id: number; name: string; sku: string; price: number; categoryId: number; active: boolean; createdAt: string; updatedAt: string; availableQuantity: number }
export interface Category { id: number; name: string; slug: string }
export interface Page<T> { content: T[]; page: number; size: number; totalElements: number; totalPages: number }
export interface CartItem { productId: number; name: string; sku: string; price: number; quantity: number; active: boolean; availableQuantity: number }
export interface Cart { version: number; items: CartItem[]; total: number; currency: string }
export type PaymentOutcome = 'SUCCESS' | 'FAILURE';
export interface CheckoutIntent { key: string; body: { cartVersion: number; paymentOutcome: PaymentOutcome } }
export interface OrderSummary { id: string; status: string; total: number; currency: string; createdAt: string }
export interface Order extends OrderSummary { items: { productId: number; name: string; sku: string; unitPrice: number; quantity: number }[]; history: { status: string; reason: string; createdAt: string }[]; paymentStatus: string }
export interface Stock { productId: number; onHand: number; reserved: number; available: number }
export interface Notification { eventId: string; orderId: string; type: string; message: string; createdAt: string }
