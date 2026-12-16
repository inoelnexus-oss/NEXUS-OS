import { adminManageVipHandler, type NhostRequest, type NhostResponse } from './_shared/vip-core.ts';

export default async function adminManageVip(req: NhostRequest, res: NhostResponse): Promise<void> {
  await adminManageVipHandler(req, res);
}
