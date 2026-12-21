import { NativeModules } from "react-native";

const fxNative = NativeModules.TvAudioFx;

export interface IFxBand {
    index: number;
    freq: number;
    gain: number;
    min: number;
    max: number;
}

export interface IFxPreset {
    id: string;
    name: string;
}

export interface IFxEffect {
    id: string;
    name: string;
}

export interface IFxState {
    supported: boolean;
    /** dsp = 安卓9+ 十段自定义频点；legacy = 老系统系统均衡器映射；none = 不支持 */
    mode: "dsp" | "legacy" | "none";
    enabled: boolean;
    presetId: string;
    effectId: string;
    effectAmount: number;
    bands: IFxBand[];
    presets: IFxPreset[];
    effects: IFxEffect[];
}

/**
 * TV 版音效引擎：10 段均衡 + 12 预设 + 11 音效，全部落在系统音频后级，
 * 对歌曲 / MV / 本地文件一视同仁。
 */
export const tvAudioFx = {
    available: !!fxNative,
    getState(): Promise<IFxState | null> {
        return fxNative ? fxNative.getState() : Promise.resolve(null);
    },
    setEnabled(enabled: boolean): Promise<boolean> {
        return fxNative ? fxNative.setEnabled(enabled) : Promise.resolve(false);
    },
    setBand(index: number, gain: number): Promise<boolean> {
        return fxNative ? fxNative.setBand(index, gain) : Promise.resolve(false);
    },
    applyPreset(id: string): Promise<boolean> {
        return fxNative ? fxNative.applyPreset(id) : Promise.resolve(false);
    },
    setEffect(id: string, amount: number): Promise<boolean> {
        return fxNative ? fxNative.setEffect(id, amount) : Promise.resolve(false);
    },
    reset(): Promise<boolean> {
        return fxNative ? fxNative.reset() : Promise.resolve(false);
    },
};
