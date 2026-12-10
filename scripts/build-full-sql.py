"""把分散的 SQL 脚本合并成一份自包含的全量初始化脚本 db/full-setup.sql。"""

import os

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..')
DB = os.path.join(ROOT, 'db')

PARTS = [
    ('schema.sql', '一、建库建表'),
    ('init-data.sql', '二、初始业务数据（档口 / 菜品 / 评价 / 用户 / 收藏 / 留言 / 登录日志）'),
    ('banner-init.sql', '三、首页轮播广告'),
    ('patch-order.sql', '四、预约订餐表与档口扩展字段'),
    ('patch-chat.sql', '五、智能客服知识库与问答日志'),
    ('patch-dish-images.sql', '六、菜品配图路径'),
    # 缺少这一段时，重置数据库后档口封面/头像全空、商家账号 100012 登录失败
    ('seed-merchant-and-assets.sql', '七、商家账号与图片素材路径回填'),
]


def main():
    header = [
        '-- 校园食堂菜品反馈评价系统 —— 数据库全量初始化脚本（自包含）',
        '-- 用法：mysql -uroot -p < db/full-setup.sql',
        '-- 或：mysql -uroot -p123456 < db/full-setup.sql',
        '--',
        '-- 本文件由 scripts/build-full-sql.py 自动生成，请勿手工修改。',
        '-- 可重复执行：会把库重置为初始状态（评价表等会先清空再灌入）。',
        '-- 包含：建表 + 业务数据 + 商家账号 + 图片素材路径（头像 / logo / 档口封面）。',
        '',
        'SET NAMES utf8mb4;',
        '',
    ]
    out = list(header)
    for idx, (name, title) in enumerate(PARTS):
        path = name if os.path.isabs(name) else os.path.join(DB, name)
        body = open(path, encoding='utf-8').read().strip()
        try:
            label = os.path.relpath(path, os.path.join(ROOT, 'db'))
            if label.startswith('..'):
                label = os.path.relpath(path, ROOT)
            label = label.replace('\\', '/')
        except ValueError:
            label = name
        out.append('-- ' + '=' * 60)
        out.append('-- ' + title + '（来源：%s）' % label)
        out.append('-- ' + '=' * 60)
        if idx > 0:  # 首段自带 CREATE DATABASE + USE，提前 USE 会报库不存在
            out.append('USE canteen_feedback;')
        out.append('')
        out.append(body)
        out.append('')

    dst = os.path.join(DB, 'full-setup.sql')
    open(dst, 'w', encoding='utf-8').write('\n'.join(out) + '\n')
    print('已生成:', dst, '%.0f KB' % (os.path.getsize(dst) / 1024))


if __name__ == '__main__':
    main()
