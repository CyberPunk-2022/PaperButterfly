import { createContext, useContext } from "react";
export const Field = createContext({
  enabled: false,
  change: (_value: unknown) => {},
});
export const defineComponent = (options: { component: Function }) =>
  options.component;
export const reactive = <T>(value: T) => value;
export const useIsStreaming = () => !useContext(Field).enabled;
export function useStateField(_id: string, value: unknown) {
  return { value, setValue: useContext(Field).change };
}
