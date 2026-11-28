-- Run in a newly created BookLoop or BookLoopTest database.
SET XACT_ABORT ON;
SET QUOTED_IDENTIFIER ON;

IF DB_NAME() NOT IN (N'BookLoop', N'BookLoopTest')
    THROW 50000, 'Select BookLoop or BookLoopTest before applying the schema.', 1;

BEGIN TRANSACTION;

IF EXISTS (
    SELECT 1
    FROM sys.tables
    WHERE schema_id = SCHEMA_ID(N'dbo')
      AND name IN (N'UNIVERSITY', N'USERS', N'BOOK', N'WISHLIST_ITEM', N'NOTIFICATION',
                   N'TRADE_PROPOSAL', N'PROPOSAL_BOOK', N'EXCHANGE', N'MESSAGE', N'MEETUP', N'LISTING_FLAG')
)
    THROW 50001, 'BookLoop tables already exist. Use a fresh database for this initial schema.', 1;

CREATE TABLE dbo.UNIVERSITY (
    university_id INT IDENTITY(1,1) CONSTRAINT PK_UNIVERSITY PRIMARY KEY,
    name NVARCHAR(100) NOT NULL,
    email_domain VARCHAR(60) COLLATE Latin1_General_100_CI_AS NOT NULL,
    CONSTRAINT UQ_UNIVERSITY_email_domain UNIQUE (email_domain)
);

CREATE TABLE dbo.USERS (
    user_id INT IDENTITY(1,1) CONSTRAINT PK_USERS PRIMARY KEY,
    university_id INT NULL,
    name NVARCHAR(80) NOT NULL,
    email NVARCHAR(100) COLLATE Latin1_General_100_CI_AS NOT NULL,
    password_hash VARCHAR(255) NOT NULL,
    role VARCHAR(6) NOT NULL,
    points INT NULL,
    trust_rating DECIMAL(3,2) NULL,
    city NVARCHAR(50) NULL,
    area NVARCHAR(50) NULL,
    is_verified BIT NOT NULL CONSTRAINT DF_USERS_verified DEFAULT (0),
    is_suspended BIT NOT NULL CONSTRAINT DF_USERS_suspended DEFAULT (0),
    verification_code_hash VARCHAR(255) NULL,
    verification_expiry DATETIME2(7) NULL,
    CONSTRAINT FK_USERS_university FOREIGN KEY (university_id) REFERENCES dbo.UNIVERSITY(university_id),
    CONSTRAINT UQ_USERS_email UNIQUE (email),
    CONSTRAINT CK_USERS_role CHECK (role IN ('MEMBER', 'ADMIN')),
    CONSTRAINT CK_USERS_member_fields CHECK (
        role = 'ADMIN' OR (university_id IS NOT NULL AND points IS NOT NULL AND trust_rating IS NOT NULL)
    ),
    CONSTRAINT CK_USERS_points CHECK (points >= 0),
    CONSTRAINT CK_USERS_trust CHECK (trust_rating BETWEEN 0.00 AND 5.00),
    CONSTRAINT CK_USERS_verification CHECK (
        (verification_code_hash IS NULL AND verification_expiry IS NULL)
        OR (verification_code_hash IS NOT NULL AND verification_expiry IS NOT NULL)
    )
);

CREATE TABLE dbo.BOOK (
    book_id INT IDENTITY(1,1) CONSTRAINT PK_BOOK PRIMARY KEY,
    owner_id INT NOT NULL,
    title NVARCHAR(150) NOT NULL,
    author NVARCHAR(100) NOT NULL,
    category NVARCHAR(50) NOT NULL,
    book_condition VARCHAR(8) NOT NULL,
    point_value INT NOT NULL,
    visibility VARCHAR(6) NOT NULL,
    status VARCHAR(9) NOT NULL CONSTRAINT DF_BOOK_status DEFAULT ('AVAILABLE'),
    is_deleted BIT NOT NULL CONSTRAINT DF_BOOK_is_deleted DEFAULT (0),
    CONSTRAINT FK_BOOK_owner FOREIGN KEY (owner_id) REFERENCES dbo.USERS(user_id),
    CONSTRAINT CK_BOOK_condition CHECK (book_condition IN ('LIKE_NEW', 'GOOD', 'FAIR', 'POOR')),
    CONSTRAINT CK_BOOK_value CHECK (point_value BETWEEN 1 AND 100),
    CONSTRAINT CK_BOOK_visibility CHECK (visibility IN ('LOBBY', 'PUBLIC')),
    CONSTRAINT CK_BOOK_status CHECK (status IN ('AVAILABLE', 'RESERVED'))
);

CREATE TABLE dbo.WISHLIST_ITEM (
    item_id INT IDENTITY(1,1) CONSTRAINT PK_WISHLIST_ITEM PRIMARY KEY,
    user_id INT NOT NULL,
    title NVARCHAR(150) NOT NULL,
    category NVARCHAR(50) NULL,
    CONSTRAINT FK_WISHLIST_ITEM_user FOREIGN KEY (user_id) REFERENCES dbo.USERS(user_id)
);

CREATE TABLE dbo.NOTIFICATION (
    notification_id INT IDENTITY(1,1) CONSTRAINT PK_NOTIFICATION PRIMARY KEY,
    user_id INT NOT NULL,
    message NVARCHAR(255) NOT NULL,
    is_read BIT NOT NULL CONSTRAINT DF_NOTIFICATION_is_read DEFAULT (0),
    created_at DATETIME2(7) NOT NULL,
    CONSTRAINT FK_NOTIFICATION_user FOREIGN KEY (user_id) REFERENCES dbo.USERS(user_id)
);

CREATE TABLE dbo.TRADE_PROPOSAL (
    proposal_id INT IDENTITY(1,1) CONSTRAINT PK_TRADE_PROPOSAL PRIMARY KEY,
    seeker_id INT NOT NULL,
    owner_id INT NOT NULL,
    requested_book_id INT NOT NULL,
    status VARCHAR(8) NOT NULL CONSTRAINT DF_TRADE_PROPOSAL_status DEFAULT ('PENDING'),
    created_at DATETIME2(7) NOT NULL,
    CONSTRAINT FK_TRADE_PROPOSAL_seeker FOREIGN KEY (seeker_id) REFERENCES dbo.USERS(user_id),
    CONSTRAINT FK_TRADE_PROPOSAL_owner FOREIGN KEY (owner_id) REFERENCES dbo.USERS(user_id),
    CONSTRAINT FK_TRADE_PROPOSAL_requested_book FOREIGN KEY (requested_book_id) REFERENCES dbo.BOOK(book_id),
    CONSTRAINT CK_TRADE_PROPOSAL_participants CHECK (seeker_id <> owner_id),
    CONSTRAINT CK_TRADE_PROPOSAL_status CHECK (status IN ('PENDING', 'ACCEPTED', 'DECLINED'))
);

CREATE TABLE dbo.PROPOSAL_BOOK (
    proposal_id INT NOT NULL,
    book_id INT NOT NULL,
    CONSTRAINT PK_PROPOSAL_BOOK PRIMARY KEY (proposal_id, book_id),
    CONSTRAINT FK_PROPOSAL_BOOK_proposal FOREIGN KEY (proposal_id) REFERENCES dbo.TRADE_PROPOSAL(proposal_id),
    CONSTRAINT FK_PROPOSAL_BOOK_book FOREIGN KEY (book_id) REFERENCES dbo.BOOK(book_id)
);

CREATE TABLE dbo.EXCHANGE (
    exchange_id INT IDENTITY(1,1) CONSTRAINT PK_EXCHANGE PRIMARY KEY,
    proposal_id INT NOT NULL,
    owner_confirmed BIT NOT NULL CONSTRAINT DF_EXCHANGE_owner_confirmed DEFAULT (0),
    seeker_confirmed BIT NOT NULL CONSTRAINT DF_EXCHANGE_seeker_confirmed DEFAULT (0),
    status VARCHAR(9) NOT NULL CONSTRAINT DF_EXCHANGE_status DEFAULT ('ACTIVE'),
    completed_at DATETIME2(7) NULL,
    settlement_amount INT NOT NULL,
    trade_snapshot NVARCHAR(MAX) NOT NULL,
    CONSTRAINT UQ_EXCHANGE_proposal UNIQUE (proposal_id),
    CONSTRAINT FK_EXCHANGE_proposal FOREIGN KEY (proposal_id) REFERENCES dbo.TRADE_PROPOSAL(proposal_id),
    CONSTRAINT CK_EXCHANGE_status CHECK (status IN ('ACTIVE', 'COMPLETED', 'NO_SHOW', 'FROZEN', 'CANCELLED')),
    CONSTRAINT CK_EXCHANGE_snapshot CHECK (ISJSON(trade_snapshot, OBJECT) = 1)
);

CREATE TABLE dbo.MESSAGE (
    message_id INT IDENTITY(1,1) CONSTRAINT PK_MESSAGE PRIMARY KEY,
    proposal_id INT NOT NULL,
    sender_id INT NOT NULL,
    content NVARCHAR(MAX) NOT NULL,
    sent_at DATETIME2(7) NOT NULL,
    CONSTRAINT FK_MESSAGE_proposal FOREIGN KEY (proposal_id) REFERENCES dbo.TRADE_PROPOSAL(proposal_id),
    CONSTRAINT FK_MESSAGE_sender FOREIGN KEY (sender_id) REFERENCES dbo.USERS(user_id)
);

CREATE TABLE dbo.MEETUP (
    meetup_id INT IDENTITY(1,1) CONSTRAINT PK_MEETUP PRIMARY KEY,
    exchange_id INT NOT NULL,
    proposer_id INT NOT NULL,
    location NVARCHAR(150) NOT NULL,
    meet_time DATETIME2(7) NOT NULL,
    status VARCHAR(10) NOT NULL CONSTRAINT DF_MEETUP_status DEFAULT ('PENDING'),
    CONSTRAINT FK_MEETUP_exchange FOREIGN KEY (exchange_id) REFERENCES dbo.EXCHANGE(exchange_id),
    CONSTRAINT FK_MEETUP_proposer FOREIGN KEY (proposer_id) REFERENCES dbo.USERS(user_id),
    CONSTRAINT CK_MEETUP_status CHECK (status IN ('PENDING', 'ACCEPTED', 'DECLINED', 'SUPERSEDED'))
);

CREATE TABLE dbo.LISTING_FLAG (
    flag_id INT IDENTITY(1,1) CONSTRAINT PK_LISTING_FLAG PRIMARY KEY,
    book_id INT NOT NULL,
    reporter_id INT NOT NULL,
    reason NVARCHAR(255) NOT NULL,
    status VARCHAR(9) NOT NULL CONSTRAINT DF_LISTING_FLAG_status DEFAULT ('PENDING'),
    resolution NVARCHAR(255) NULL,
    CONSTRAINT FK_LISTING_FLAG_book FOREIGN KEY (book_id) REFERENCES dbo.BOOK(book_id),
    CONSTRAINT FK_LISTING_FLAG_reporter FOREIGN KEY (reporter_id) REFERENCES dbo.USERS(user_id),
    CONSTRAINT CK_LISTING_FLAG_status CHECK (status IN ('PENDING', 'RESOLVED', 'DISMISSED'))
);

CREATE INDEX IX_USERS_university ON dbo.USERS (university_id, city, area);
CREATE INDEX IX_USERS_location ON dbo.USERS (city, area);
CREATE INDEX IX_USERS_area ON dbo.USERS (area);
CREATE INDEX IX_BOOK_owner ON dbo.BOOK (owner_id, is_deleted, status);
CREATE INDEX IX_BOOK_market ON dbo.BOOK (visibility, is_deleted, category, book_condition, point_value) INCLUDE (owner_id, status, title, author);
CREATE INDEX IX_WISHLIST_ITEM_user ON dbo.WISHLIST_ITEM (user_id);
CREATE INDEX IX_WISHLIST_ITEM_title ON dbo.WISHLIST_ITEM (title);
CREATE INDEX IX_NOTIFICATION_user_time ON dbo.NOTIFICATION (user_id, created_at DESC, notification_id DESC);
CREATE INDEX IX_TRADE_PROPOSAL_seeker ON dbo.TRADE_PROPOSAL (seeker_id, created_at DESC);
CREATE INDEX IX_TRADE_PROPOSAL_owner ON dbo.TRADE_PROPOSAL (owner_id, created_at DESC);
CREATE INDEX IX_TRADE_PROPOSAL_requested ON dbo.TRADE_PROPOSAL (requested_book_id);
CREATE INDEX IX_PROPOSAL_BOOK_book ON dbo.PROPOSAL_BOOK (book_id);
CREATE INDEX IX_EXCHANGE_status ON dbo.EXCHANGE (status);
CREATE INDEX IX_MESSAGE_thread ON dbo.MESSAGE (proposal_id, message_id);
CREATE INDEX IX_MEETUP_exchange ON dbo.MEETUP (exchange_id, meet_time DESC);
CREATE UNIQUE INDEX UX_MEETUP_accepted ON dbo.MEETUP (exchange_id) WHERE status = 'ACCEPTED';
CREATE INDEX IX_LISTING_FLAG_status ON dbo.LISTING_FLAG (status, flag_id);

COMMIT TRANSACTION;
