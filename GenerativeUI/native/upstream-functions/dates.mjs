import { date } from "./helpers.mjs";
import { defineFunction } from "@openuidev/lang-core";
import { z } from "zod/v4";
//#region src/lib/functions/dates.ts
const DAY = 864e5;
const DATE_ONLY = /^(\d{4})-(\d{2})-(\d{2})$/;
function parseDate(value) {
	if (typeof value === "string") {
		const m = DATE_ONLY.exec(value.trim());
		if (m) {
			const [y, mo, d] = [
				Number(m[1]),
				Number(m[2]),
				Number(m[3])
			];
			const utc = Date.UTC(y, mo - 1, d);
			const check = new Date(utc);
			if (check.getUTCMonth() !== mo - 1 || check.getUTCDate() !== d) throw new Error(`invalid date "${value}"`);
			return {
				day: utc / DAY,
				instant: null
			};
		}
	}
	const instant = new Date(value);
	if (Number.isNaN(instant.getTime())) throw new Error(`invalid date "${value}"`);
	return {
		day: Date.UTC(instant.getFullYear(), instant.getMonth(), instant.getDate()) / DAY,
		instant
	};
}
function isoDay(day) {
	return new Date(day * DAY).toISOString().slice(0, 10);
}
const STYLES = {
	date: {
		month: "short",
		day: "numeric",
		year: "numeric"
	},
	short: {
		month: "short",
		day: "numeric"
	},
	long: {
		weekday: "long",
		month: "long",
		day: "numeric",
		year: "numeric"
	},
	weekday: { weekday: "short" },
	month: {
		month: "short",
		year: "numeric"
	},
	time: {
		hour: "numeric",
		minute: "2-digit"
	},
	datetime: {
		month: "short",
		day: "numeric",
		hour: "numeric",
		minute: "2-digit"
	}
};
const Now = defineFunction({
	name: "Now",
	description: "The current date and time as an ISO string",
	params: z.object({}),
	returns: z.string(),
	fn: () => (/* @__PURE__ */ new Date()).toISOString()
});
const FormatDate = defineFunction({
	name: "FormatDate",
	description: "A date as text: \"date\" Oct 9, 2026 (default), \"short\" Oct 9, \"long\" Friday, October 9, 2026, \"weekday\" Fri, \"month\" Oct 2026, \"time\" 9:30 PM, \"datetime\", \"iso\" 2026-10-09. Dates are \"YYYY-MM-DD\", ISO or a timestamp; \"time\" and \"datetime\" need a timestamp or an ISO date-time, as a plain date has no time",
	params: z.object({
		date: date(),
		style: z.enum([
			"date",
			"short",
			"long",
			"weekday",
			"month",
			"time",
			"datetime",
			"iso"
		]).optional()
	}),
	returns: z.string(),
	fn: ({ date, style = "date" }) => {
		const { day, instant } = parseDate(date);
		if (style === "iso") return isoDay(day);
		return (instant ?? new Date(day * DAY)).toLocaleString("en-US", {
			...STYLES[style],
			...instant ? {} : { timeZone: "UTC" }
		});
	}
});
const AddDays = defineFunction({
	name: "AddDays",
	description: "The date days later (negative: earlier), as \"YYYY-MM-DD\"",
	params: z.object({
		date: date(),
		days: z.number()
	}),
	returns: z.string(),
	fn: ({ date, days }) => isoDay(parseDate(date).day + Math.trunc(days))
});
const DaysBetween = defineFunction({
	name: "DaysBetween",
	description: "Calendar days from one date to another (negative if to is earlier)",
	params: z.object({
		from: date(),
		to: date()
	}),
	returns: z.number(),
	fn: ({ from, to }) => parseDate(to).day - parseDate(from).day
});
const Today = defineFunction({
	name: "Today",
	description: "Today's date in the viewer's time zone, as \"YYYY-MM-DD\"",
	params: z.object({}),
	returns: z.string(),
	fn: () => isoDay(parseDate(Date.now()).day)
});
/** Year, month (0-11) and day of a calendar day. */
function ymd(day) {
	const d = new Date(day * DAY);
	return [
		d.getUTCFullYear(),
		d.getUTCMonth(),
		d.getUTCDate()
	];
}
const dateFunctions = [
	Now,
	Today,
	FormatDate,
	AddDays,
	defineFunction({
		name: "AddMonths",
		description: "The date months later (negative: earlier), kept within the month (Jan 31 + 1 is Feb 28), as \"YYYY-MM-DD\"; 12 months is a year",
		params: z.object({
			date: date(),
			months: z.number()
		}),
		returns: z.string(),
		fn: ({ date, months }) => {
			const [y, m, d] = ymd(parseDate(date).day);
			const target = m + Math.trunc(months);
			const last = new Date(Date.UTC(y, target + 1, 0)).getUTCDate();
			return isoDay(Date.UTC(y, target, Math.min(d, last)) / DAY);
		}
	}),
	DaysBetween,
	defineFunction({
		name: "MonthsBetween",
		description: "Whole months from one date to another (negative if to is earlier); @Floor(@MonthsBetween(birthday, @Today()) / 12) is an age",
		params: z.object({
			from: date(),
			to: date()
		}),
		returns: z.number(),
		fn: ({ from, to }) => {
			const [y1, m1, d1] = ymd(parseDate(from).day);
			const [y2, m2, d2] = ymd(parseDate(to).day);
			let months = (y2 - y1) * 12 + (m2 - m1);
			if (months > 0 && d2 < d1) months -= 1;
			if (months < 0 && d2 > d1) months += 1;
			return months;
		}
	}),
	defineFunction({
		name: "StartOf",
		description: "First day of the date's \"week\" (Monday), \"month\" or \"year\", as \"YYYY-MM-DD\"",
		params: z.object({
			date: date(),
			unit: z.enum([
				"week",
				"month",
				"year"
			])
		}),
		returns: z.string(),
		fn: ({ date, unit }) => {
			const day = parseDate(date).day;
			const [y, m] = ymd(day);
			if (unit === "week") return isoDay(day - (new Date(day * DAY).getUTCDay() + 6) % 7);
			return isoDay(Date.UTC(y, unit === "month" ? m : 0, 1) / DAY);
		}
	})
];
//#endregion
export { dateFunctions, isoDay, parseDate };
