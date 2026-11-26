import { parserModel } from "./parse";
import { riskModel } from "./risk";
import { receiptModel } from "./receipt";

/**
 * Must run inside a user gesture (Chrome's Prompt API requires user activation to
 * start the Gemini Nano download). Every hybrid model gets initialised so that
 * ONLY_ON_DEVICE requests never try to download without activation.
 */
export async function enableOnDevice(onProgress: (p: number) => void) {
  const results = await Promise.allSettled([
    parserModel().initializeDeviceModel(onProgress),
    riskModel().initializeDeviceModel(),
    receiptModel().initializeDeviceModel(),
  ]);
  const textOk = results[0].status === "fulfilled" || results[1].status === "fulfilled";
  if (!textOk) throw (results[0] as PromiseRejectedResult).reason;
  return { multimodal: results[2].status === "fulfilled" };
}
