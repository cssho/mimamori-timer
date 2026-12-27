package jp.local.timeguard;

/** 保護者のスマホから届く延長の指示。通知のボタンが送る本文を作り、届いた本文を読む。Android APIに依存しない。 */
final class RemoteExtend {
    /** ボタンにする分数。ntfyのボタンは3個まで。 */
    static final int[] MINUTES = {30, 60, 120};

    static String body(String day, int minutes) { return "extend " + day + " " + minutes; }

    /** 今日の日付で、ボタンにある分数の指示だけを受け付ける。それ以外は0。 */
    static int parse(String body, String today) {
        if (body == null) return 0;
        for (int m : MINUTES) if (body.equals(body(today, m))) return m;
        return 0;
    }
}
