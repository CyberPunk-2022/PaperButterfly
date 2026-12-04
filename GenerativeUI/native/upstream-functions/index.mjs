import { colorFunctions } from "./colors.mjs";
import { dateFunctions } from "./dates.mjs";
import { dataFunctions } from "./data.mjs";
import { listFunctions } from "./lists.mjs";
import { numberFunctions } from "./numbers.mjs";
import { textFunctions } from "./text.mjs";
//#region src/lib/functions/index.ts
/**
* Generic functions the model calls as @Name(args) to compute inside a page:
* edit lists held in $variables, do the math, format text and dates, and
* shape Query rows for charts. They are pure except @Random, @Pick, @Shuffle,
* @Now and @Today. Bad arguments, or a throw, make a call evaluate to null.
*/
const functions = [
	...listFunctions,
	...numberFunctions,
	...textFunctions,
	...colorFunctions,
	...dateFunctions,
	...dataFunctions
];
//#endregion
export { functions };
