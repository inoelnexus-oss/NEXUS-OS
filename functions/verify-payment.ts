import { verifyPaymentHandler, type NhostRequest, type NhostResponse } from './_shared/vip-core.ts';

export default async function verifyPayment(req: NhostRequest, res: NhostResponse): Promise<void> {
  await verifyPaymentHandler(req, res);
}
