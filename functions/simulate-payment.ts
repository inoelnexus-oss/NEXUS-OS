import { simulatePaymentHandler, type NhostRequest, type NhostResponse } from './_shared/vip-core.ts';

export default async function simulatePayment(req: NhostRequest, res: NhostResponse): Promise<void> {
  await simulatePaymentHandler(req, res);
}
