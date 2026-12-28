"use strict";
Object.defineProperty(exports, "__esModule", { value: true });
exports.checkInDay = void 0;
const checkInDay = (now) => Math.floor((now + 330 * 60_000) / 86_400_000);
exports.checkInDay = checkInDay;
